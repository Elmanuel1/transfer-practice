#!/usr/bin/env bash
# bankload/run.sh <speed|copies|limit> <how long the bank needs, ms>: the real proxy against a bank, payments a second.
set -euo pipefail
PART=$1 DELAY=$2 WARM=${WARM:-14} MEASURE=${MEASURE:-15}
IMAGE=postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
OUT=$PWD/build/bankload; rm -rf "$OUT"; mkdir -p "$OUT"
trap 'docker rm -fv first second client bank one two three four > /dev/null 2>&1 || true' EXIT
sql() { docker exec -i first psql -U postgres -v ON_ERROR_STOP=1 -qtA "$@"; }
docker network create compare > /dev/null
docker run -d --name first --network compare --shm-size 512m -e POSTGRES_HOST_AUTH_METHOD=trust "$IMAGE" \
    -c max_connections=200 -c shared_buffers=512MB -c wal_keep_size=2GB -c max_wal_size=8GB > /dev/null
for _ in $(seq 60); do sql -h 127.0.0.1 -c 'SELECT 1' > /dev/null 2>&1 && break; sleep 1; done
sql -c "ALTER SYSTEM SET listen_addresses = '*'"
docker exec first sh -c 'echo "host replication all all trust" >> "$PGDATA/pg_hba.conf"'; sql -c 'SELECT pg_reload_conf()' > /dev/null
docker run -d --name second --network compare --user postgres --shm-size 512m --entrypoint sh "$IMAGE" -c \
    'pg_basebackup -h first -U postgres -D "$PGDATA" -R -X stream && chmod 700 "$PGDATA" && exec postgres -c max_connections=200 -c shared_buffers=512MB' > /dev/null
for _ in $(seq 60); do [ "$(sql -c 'SELECT count(*) FROM pg_stat_replication')" = 1 ] && break; sleep 1; done
# Its network is that of the bank and of the proxies, so the bank is on their machine and the database is not.
docker run -d --name client --network compare --entrypoint sleep "$IMAGE" infinity > /dev/null
sudo modprobe sch_netem || { sudo apt-get update -qq; sudo apt-get install -y -qq "linux-modules-extra-$(uname -r)" > /dev/null; sudo modprobe sch_netem; }
slow() { sudo nsenter -t "$(docker inspect -f '{{.State.Pid}}' "$1")" -n tc qdisc add dev eth0 root netem delay "$2"; }
slow client 0.5ms; slow second 1ms
sql -c 'CREATE DATABASE seed'
cat flyway/bank/V*.sql bankload/seed.sql | sql -d seed
sql -c "ALTER SYSTEM SET synchronous_standby_names = '*'"; sql -c 'SELECT pg_reload_conf()' > /dev/null; sleep 2
[ "$(sql -c 'SELECT sync_state FROM pg_stat_replication')" = sync ] || { echo 'the standby does not confirm'; exit 1; }

java_in_client() { # <name> <arguments of java...>
    docker run -d --name "$1" --network container:client -v "$JAVA_HOME:/java:ro" -v "$PWD:/work:ro" -w /work ubuntu:24.04 /java/bin/java "${@:2}" > /dev/null
}
paid() { sql -d run -c "SELECT extract(epoch FROM clock_timestamp()), count(*) FROM payments WHERE status = 'PAID'"; }
cpu() { awk '/^cpu /{print $5+$6, $2+$3+$4+$5+$6+$7+$8+$9}' /proc/stat; }
JAR=$(ls fictional-bank-proxy/build/libs/fictional-bank-proxy-*[0-9].jar); JAR=${JAR#"$PWD"/}

one_run() { # <name> <mode> <open calls of a copy> <copies> <limit of the bank> <who limits> <rate> <burst>
    docker rm -f bank one two three four > /dev/null 2>&1 || true
    sql -c 'DROP DATABASE IF EXISTS run WITH (FORCE)' -c 'CREATE DATABASE run TEMPLATE seed' -c CHECKPOINT
    java_in_client bank -Xmx512m -Dsun.net.httpserver.nodelay=true -Dsun.net.httpserver.maxIdleConnections=20000 -Dsun.net.httpserver.idleInterval=300 \
        bankload/SlowBank.java 9000 "$DELAY" "$5"
    local names=(one two three four) i batch=50
    [[ $2 != *:* ]] || batch=${2#*:}
    for ((i = 0; i < $4; i++)); do
        java_in_client "${names[i]}" -Xmx768m "-Dtrial.mode=${2%:*}" "-Dtrial.batch=$batch" "-Dtrial.limit=$6" "-Dtrial.rate=$7" "-Dtrial.burst=$8" -jar "$JAR" \
            --management.otlp.metrics.export.enabled=false --spring.datasource.url=jdbc:postgresql://first/run --spring.datasource.username=postgres \
            --bank-proxy.url=http://127.0.0.1:9000 --fictional-bank.key=k --fictional-bank.webhook-key=w \
            --spring.grpc.server.port=$((9100 + i)) --server.port=$((9200 + i)) --bank-proxy.open-calls="$3" --bank-proxy.stop-unsent-after=5h
    done
    sleep "$WARM"
    before=$(paid) before_cpu=$(cpu); sleep "$MEASURE"; after=$(paid) after_cpu=$(cpu)
    stats=$(docker exec client wget -qO- http://127.0.0.1:9000/stats)
    # A payment is waiting when the bank did not take it, or its answer was not saved.
    waiting=$(sql -d run -c "SELECT count(*) FROM payments WHERE status = 'IN_PROGRESS' AND claimed_until IS NULL")
    left=$(sql -d run -c "SELECT count(*) FROM payments WHERE status = 'PENDING'")
    sleep 1
    unpaid=0
    for ((i = 0; i < $4; i++)); do docker logs "${names[i]}" > "$OUT/log-$i.txt" 2>&1; grep -E 'WARN|ERROR' "$OUT/log-$i.txt" | sed -E 's/.*: //; s/[0-9a-f-]{36}/ID/g' | sort | uniq -c | sort -rn | head -4 | sed "s/^/   log $1: /" || true; done
    # Only what is final here counts, and the bank must have taken each of them.
    python3 - "$1" "$3" "$4" "$before" "$after" "$before_cpu" "$after_cpu" "$stats" "$waiting" "$left" "$unpaid" <<'P' | tee -a "$OUT/report.md"
import sys
name,calls,copies,b,a,bc,ac,stats,waiting,left,_=sys.argv[1:]
(t0,n0),(t1,n1)=[tuple(map(float,x.split('|'))) for x in (b,a)]
(i0,c0),(i1,c1)=[tuple(map(float,x.split())) for x in (bc,ac)]
taken,twice,refused,most,second=map(int,stats.split())
assert twice==0, 'paid twice'
assert taken>=n1, 'a payment is PAID that the bank never took'
assert int(left)>0, 'ran out of work'
print(f"| {name} | {copies} | {calls} | {(n1-n0)/(t1-t0):.0f} | {most} | {second} | {refused} | {waiting} | {100-100*(i1-i0)/(c1-c0):.0f}% |")
P
}
echo "### $PART, the bank needs $DELAY ms

| How | Copies | Most open calls of a copy | Paid a second | Most open at the bank | Most in a second at the bank | Refused by the bank | Wait for a question | Processors busy |
|---|---|---|---|---|---|---|---|---|" > "$OUT/report.md"
if [ "$PART" = speed ]; then
    for calls in 200 1000; do
        one_run 'pick 1, save 1 (today)' one $calls 1 0 none 1 1
        one_run 'pick up to 50, save 1' pick $calls 1 0 none 1 1
        one_run 'pick up to 50, save together' both $calls 1 0 none 1 1
    done
    one_run 'pick up to 100, save together' both:100 1000 1 0 none 1 1
    one_run 'pick up to 50, save together' both 4000 1 0 none 1 1
    one_run 'pick up to 100, save together' both:100 4000 1 0 none 1 1
elif [ "$PART" = copies ]; then
    for copies in 1 2 4; do
        one_run 'pick 1, save 1 (today)' one 200 $copies 0 none 1 1
        one_run 'pick up to 50, save together' both 200 $copies 0 none 1 1
    done
else
    # The bank takes 500 in any second. We aim at 450, and at most 45 at once.
    one_run 'no limit on our side' both 200 2 500 none 1 1
    one_run 'each copy has half' both 200 2 500 local 225 22
    one_run 'one shared count in the database' both 200 2 500 shared 450 45
    one_run 'each copy has half, one copy stopped' both 200 1 500 local 225 22
    one_run 'one shared count, one copy stopped' both 200 1 500 shared 450 45
fi
