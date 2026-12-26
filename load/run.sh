#!/usr/bin/env bash
# Runs the ledger under load, and breaks things while callers pay. Prints the speeds, and fails when an answer or a
# balance is wrong. Needs Linux, Docker and Java 25. CALLERS and DURATION change the load.
set -euo pipefail
cd "$(dirname "$0")/.."

CALLERS=${CALLERS:-200}
DURATION=${DURATION:-20s}
POSTGRES=postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
K6=grafana/k6:2.4.0@sha256:d41bb79cd8de5a7ad619b53570e3712633e8bff0937010a5c6c57a4747e7a276
SERVER=ledger-load-postgres
PORT=55432
OUT=$PWD/build/load
declare -A pids

fail() { echo "FAILED: $*" >&2; exit 1; }
sql() { docker exec -i "$SERVER" psql -h 127.0.0.1 -p "$PORT" -U postgres -d ledger -v ON_ERROR_STOP=1 -qtA "$@"; }
until_true() { for _ in $(seq 100); do "$@" > /dev/null 2>&1 && return; sleep 0.3; done; fail "waited too long for: $*"; }

stop_all() {
    status=$?
    [ "$status" = 0 ] || tail -n 30 "$OUT"/*.log || true
    [ "${#pids[@]}" = 0 ] || kill "${pids[@]}" 2> /dev/null || true
    docker rm -f "$SERVER" > /dev/null 2>&1 || true
}
trap stop_all EXIT

start() { # <app> <port> <user>
    SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PORT/ledger" SPRING_DATASOURCE_USERNAME=$3 \
        java -Xmx512m -jar "$1"/build/libs/"$1"-*.jar --spring.grpc.server.port="$2" --management.otlp.metrics.export.enabled=false \
        >> "$OUT/$1-$2.log" 2>&1 &
    pids[$2]=$!
    until_true bash -c "echo > /dev/tcp/127.0.0.1/$2"
}

port_of_writer() {
    for port in 9190 9191; do
        if grep 'This instance is' "$OUT/ledger-service-$port.log" | tail -n 1 | grep -q 'This instance is the writer'; then
            echo "$port"
            return
        fi
    done
    return 1
}

kill_the_writer() {
    for _ in 1 2; do
        port=$(port_of_writer)
        kill -9 "${pids[$port]}"
        sleep 5
        start ledger-service "$port" ledger_service
    done
}

cut_the_connection() {
    for _ in 1 2 3 4 5; do
        sql -c "SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND granted" > /dev/null
        sleep 2
    done
}

stop_the_database() {
    docker kill "$SERVER" > /dev/null
    sleep 10
    docker start "$SERVER" > /dev/null
}

check() {
    sql < load/wrong_answers.sql
    sql < ledger-service/src/testFixtures/resources/wrong_books.sql
}

run() { # <name> <payments> <callers> <readers> <bad requests> [what breaks]
    sql -c 'TRUNCATE told'
    : > "$OUT/$1.tsv"
    docker run --rm --network host --memory 2g --user "$(id -u)" -v "$PWD/load:/load:ro" -v "$OUT:/out" \
        -v "$PWD/ledger-api/src/main/proto:/proto:ro" -e NAME="$1" -e PAYMENTS="$2" -e CALLERS="$3" -e READERS="$4" \
        -e BAD_REQUESTS="$5" -e DURATION="$DURATION" "$K6" run --quiet --log-format raw --console-output "/out/$1.tsv" /load/callers.js \
        > "$OUT/$1-k6.log" 2>&1 &
    callers=$!
    if [ -n "${6:-}" ]; then
        sleep 5
        "$6"
    fi
    wait "$callers" || fail "k6 failed in $1"
    until_true sql -c 'SELECT 1'
    sql -c 'COPY told FROM STDIN' < "$OUT/$1.tsv"
    [ "$(sql -c "SELECT count(*) > 1000 FROM told WHERE asked <> 'read'")" = t ] || fail "$1 made too few payments to prove anything"
    if [ -n "${6:-}" ]; then
        [ "$(sql -c 'SELECT max(took) > 200 FROM told')" = t ] || fail "nobody noticed $6"
    fi
    problems=$(check)
    [ -z "$problems" ] || fail "$1: $(head -n 20 <<< "$problems")"
    sql -v name="$1" < load/report.sql | tee -a "$OUT/report.md"
}

rm -rf "$OUT"
mkdir -p "$OUT"
./gradlew --quiet :ledger-service:bootJar :ledger-reader:bootJar
docker build --quiet -t ledger-migrations -f flyway/Dockerfile flyway/ledger > /dev/null

docker run -d --name "$SERVER" --network host --memory 2g --shm-size 256m -e POSTGRES_HOST_AUTH_METHOD=trust -e POSTGRES_DB=ledger \
    "$POSTGRES" -p "$PORT" -c listen_addresses=127.0.0.1 > /dev/null
until_true sql -c 'SELECT 1'
docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$PORT/ledger" -e FLYWAY_USER=postgres ledger-migrations > /dev/null
sql < load/setup.sql

for port in 9190 9191; do start ledger-service "$port" ledger_service; done
for port in 9290 9291; do start ledger-reader "$port" ledger_reader; done
until_true port_of_writer

cat > "$OUT/report.md" <<'TABLE'
| Case | What | Answers | In a second | 95% within, ms | Later than 200 ms | Longest wait, ms | Longest pause, ms |
|---|---|---|---|---|---|---|---|
TABLE
for payments in one_currency two_currencies through_a_bank; do
    run "$payments" "$payments" "$CALLERS" 0 false
    run "${payments}_and_reads" "$payments" "$CALLERS" 100 false
done
run without_a_bad_request one_currency 600 0 false
run with_bad_requests one_currency 600 0 true
grep -q 'requests were not saved' "$OUT"/ledger-service-*.log || fail 'no batch failed because of a bad request'
run writer_killed through_a_bank "$CALLERS" 0 false kill_the_writer
run connection_cut through_a_bank "$CALLERS" 0 false cut_the_connection
run database_stopped through_a_bank "$CALLERS" 0 false stop_the_database

# The check itself must find a payment that is missing, and a wrong balance.
sql -c "INSERT INTO told VALUES ('pay', 'never_recorded', 0, 0, 'OUTCOME_RECORDED')"
sql -c "UPDATE balances SET balance = balance + 1 WHERE account_id = 'customer_1' AND currency = 'USD'"
[ "$(check | wc -l)" = 2 ] || fail 'the check does not find a wrong answer and a wrong balance'
