#!/usr/bin/env bash
# compare/run.sh <bank|ledger> <none|network>: many workers with SKIP LOCKED against one writer with batches.
set -euo pipefail
PART=$1 DELAY=$2 SECONDS_EACH=${SECONDS_EACH:-10} ROUNDS=${ROUNDS:-3}
IMAGE=postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
OUT=$PWD/build/compare; rm -rf "$OUT"; mkdir -p "$OUT"
trap 'docker rm -fv first second client > /dev/null 2>&1 || true' EXIT
sql() { docker exec -i first psql -U postgres -v ON_ERROR_STOP=1 -qtA "$@"; }
docker network create compare > /dev/null
docker run -d --name first --network compare --shm-size 512m -e POSTGRES_HOST_AUTH_METHOD=trust "$IMAGE" \
    -c max_connections=200 -c shared_buffers=512MB -c wal_keep_size=2GB -c max_wal_size=8GB > /dev/null
for _ in $(seq 60); do sql -h 127.0.0.1 -c 'SELECT 1' > /dev/null 2>&1 && break; sleep 1; done
sql -c "ALTER SYSTEM SET listen_addresses = '*'" -c 'SELECT 1' > /dev/null
docker exec first sh -c 'echo "host replication all all trust" >> "$PGDATA/pg_hba.conf"'; sql -c 'SELECT pg_reload_conf()' > /dev/null
docker run -d --name second --network compare --user postgres --shm-size 512m --entrypoint sh "$IMAGE" -c \
    'pg_basebackup -h first -U postgres -D "$PGDATA" -R -X stream && chmod 700 "$PGDATA" && exec postgres -c max_connections=200 -c shared_buffers=512MB' > /dev/null
for _ in $(seq 60); do [ "$(sql -c 'SELECT count(*) FROM pg_stat_replication')" = 1 ] && break; sleep 1; done
docker run -d --name client --network compare --entrypoint sleep "$IMAGE" infinity > /dev/null
if [ "$DELAY" = network ]; then
    sudo modprobe sch_netem || { sudo apt-get update -qq; sudo apt-get install -y -qq "linux-modules-extra-$(uname -r)" > /dev/null; sudo modprobe sch_netem; }
    slow() { sudo nsenter -t "$(docker inspect -f '{{.State.Pid}}' "$1")" -n tc qdisc add dev eth0 root netem delay "$2"; }
    slow client 0.5ms; slow second 1ms
fi
# Before the standby has to confirm, so that it is quick.
sql -c 'CREATE DATABASE seed'
if [ "$PART" = bank ]; then cat flyway/bank/V*.sql compare/seed_bank.sql; else cat flyway/ledger/V*.sql compare/seed_ledger.sql; fi | sql -d seed
sql -c "ALTER SYSTEM SET synchronous_standby_names = '*'" ; sql -c 'SELECT pg_reload_conf()' > /dev/null; sleep 2
[ "$(sql -c 'SELECT sync_state FROM pg_stat_replication')" = sync ] || { echo 'the standby does not confirm'; exit 1; }
docker exec client ping -c 3 first | tail -1; docker exec client ping -c 3 second | tail -1

make_script() { # <file> <lock> <take> <order>
    python3 - "$@" <<'P' > "$OUT/script.sql"
import sys
s=open(sys.argv[1]).read()
for name,value in zip(('@LOCK@','@TAKE@','@ORDER@'),sys.argv[2:]): s=s.replace(name,value)
print(s)
P
    docker cp -q "$OUT/script.sql" client:/script.sql
}
SKIP='FOR UPDATE SKIP LOCKED'
TAKE='WITH due AS (SELECT id FROM requests WHERE NOT done ORDER BY id LIMIT :n FOR UPDATE SKIP LOCKED) UPDATE requests r SET done = TRUE FROM due WHERE r.id = due.id;'
# So that two workers never wait for each other in a circle.
ORDER="SELECT 1 FROM balances WHERE currency = 'USD' AND account_id IN (SELECT 'acc_' || (1 + abs(hashint8(:base::bigint + i)::bigint) % :customers::int) FROM generate_series(1, :n::int) i) ORDER BY account_id FOR UPDATE;"

one_run() { # <name> <connections> <payments at a time> <customers>
    sql -c 'DROP DATABASE IF EXISTS run WITH (FORCE)' -c 'CREATE DATABASE run TEMPLATE seed' -c CHECKPOINT
    docker exec client pgbench -h first -U postgres -n -M prepared -c "$2" -j 2 -T "$SECONDS_EACH" -D n="$3" -D customers="$4" -f /script.sql run > "$OUT/pgbench.txt" 2>&1 \
        || { cat "$OUT/pgbench.txt"; exit 1; }
    tps=$(sed -nE 's/^tps = ([0-9.]+).*/\1/p' "$OUT/pgbench.txt"); done_=$(sed -nE 's/.*actually processed: ([0-9]+).*/\1/p' "$OUT/pgbench.txt")
    late=$(sed -nE 's/^latency average = ([0-9.]+).*/\1/p' "$OUT/pgbench.txt")
    if [ "$PART" = bank ]; then
        saved=$(sql -d run -c "SELECT count(*) FROM payments WHERE status = 'PAID'")
        left=$(sql -d run -c "SELECT count(*) FROM payments WHERE status = 'PENDING'")
    else
        saved=$(sql -d run -c "SELECT count(*) FROM ledger_transactions WHERE to_account_id = 'in_transit' AND client_id NOT LIKE 'old-%'")
        left=$(sql -d run -c "SELECT count(*) FROM requests WHERE NOT done")
        wrong=$(sql -d run -c "SELECT count(*) FROM balances b LEFT JOIN (SELECT account_id, sum(amount) total FROM ledger_entries GROUP BY 1) e USING (account_id) WHERE b.balance <> b.starting_balance + coalesce(e.total, 0)")
        [ "$wrong" = 0 ] || { echo "$1: $wrong wrong balances"; exit 1; }
    fi
    # Nothing done twice, nothing lost, and never out of work.
    [ "$saved" = $((done_ * $3)) ] || { echo "$1: $saved saved, but $done_ x $3 done"; exit 1; }
    [ "$left" -gt 0 ] || { echo "$1 ran out of work"; exit 1; }
    echo "$1|$2|$3|$4|$(python3 -c "print(round($tps * $3))")|$late" | tee -a "$OUT/runs.txt"
}

bank() { # <round>
    for c in 10 20 50; do make_script compare/bank_one.sql "$SKIP"; one_run 'workers, SKIP LOCKED, one at a time' $c 1 1; done
    for c in 10 20; do make_script compare/bank_one.sql 'FOR UPDATE'; one_run 'workers that wait for the lock, one at a time' $c 1 1; done
    make_script compare/bank_batch.sql "$SKIP"; one_run 'workers, SKIP LOCKED, batches' 10 50 1
    make_script compare/bank_batch.sql ''; one_run 'one writer, one at a time' 1 1 1
    make_script compare/bank_batch.sql ''; one_run 'one writer, batches' 1 500 1
}
ledger() {
    for customers in 10000 1; do
        for c in 10 20 50; do make_script compare/ledger.sql '' '' ''; one_run 'workers, one at a time, no queue' $c 1 $customers; done
        make_script compare/ledger.sql '' "$TAKE" ''; one_run 'workers, SKIP LOCKED queue, one at a time' 20 1 $customers
        make_script compare/ledger.sql '' "$TAKE" "$ORDER"; one_run 'workers, SKIP LOCKED queue, batches' 10 50 $customers
        make_script compare/ledger.sql '' '' ''; one_run 'one writer, one at a time' 1 1 $customers
        make_script compare/ledger.sql '' '' ''; one_run 'one writer, batches' 1 500 $customers
    done
}
for _ in $(seq "$ROUNDS"); do "$PART"; done
# Where the time of one batch goes. After the measurements, because writing it down costs time.
if [ "$PART" = ledger ]; then
    sql -c 'DROP DATABASE IF EXISTS run WITH (FORCE)' -c 'CREATE DATABASE run TEMPLATE seed'
    make_script compare/ledger.sql '' '' ''
    docker exec -e PGOPTIONS='-c session_preload_libraries=auto_explain -c auto_explain.log_min_duration=5 -c auto_explain.log_analyze=on -c auto_explain.log_triggers=on' \
        client pgbench -h first -U postgres -n -M prepared -c 1 -t 40 -D n=500 -D customers=10000 -f /script.sql run > /dev/null 2>&1
    docker logs first 2>&1 | tail -n 170 | cut -c1-190 | sed 's/^/PLAN /'
fi
python3 - "$OUT/runs.txt" "$PART" "$DELAY" <<'P' | tee "$OUT/report.md"
import sys,statistics as st
rows={}
for l in open(sys.argv[1]):
    *k,rate,late=l.strip().split('|'); rows.setdefault(tuple(k),[]).append((int(rate),float(late)))
print(f"### {sys.argv[2]}, delay: {sys.argv[3]}\n\n| How | Connections | At a time | Customers | Payments a second (middle) | Lowest to highest | One round, ms |\n|---|---|---|---|---|---|---|")
for k,v in rows.items():
    r=[x[0] for x in v]; print("| "+" | ".join(k)+f" | {round(st.median(r))} | {min(r)} to {max(r)} | {st.median(x[1] for x in v):.1f} |")
P
