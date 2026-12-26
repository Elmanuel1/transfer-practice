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
CLIENTS=ledger-load-k6
PORT=55432
OUT=$PWD/build/load
declare -A pids=()

fail() { echo "FAILED: $*" >&2; exit 1; }
sql() { docker exec -i "$SERVER" psql -h 127.0.0.1 -p "$PORT" -U postgres -d ledger -v ON_ERROR_STOP=1 -qtA "$@"; }
until_true() { for _ in $(seq 100); do "$@" > /dev/null 2>&1 && return; sleep 0.3; done; fail "waited too long for: $*"; }

stop_all() {
    status=$?
    [ "$status" = 0 ] || tail -n 30 "$OUT"/*.log || true
    [ "${#pids[@]}" = 0 ] || kill "${pids[@]}" 2> /dev/null || true
    docker rm -fv "$CLIENTS" "$SERVER" > /dev/null 2>&1 || true
}
# Another run on this machine has the same ports, containers and files, and this one would remove them.
exec 9> /tmp/ledger-load-test.lock
flock --nonblock 9 || fail 'another load test runs on this machine'
trap stop_all EXIT

start() { # <app> <port> <user>
    # The one with its version, and not the plain one or the one with test classes.
    jar=$(ls "$1"/build/libs/"$1"-*[0-9].jar)
    SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PORT/ledger" SPRING_DATASOURCE_USERNAME=$3 \
        java -Xmx512m -jar "$jar" --spring.grpc.server.port="$2" --management.otlp.metrics.export.enabled=false \
        >> "$OUT/$1-$2.log" 2>&1 &
    pids[$2]=$!
    until_true bash -c "echo > /dev/tcp/127.0.0.1/$2"
}

# The process whose connection has the lock.
writer() {
    port=$(sql -c "SELECT client_port FROM pg_locks JOIN pg_stat_activity USING (pid) WHERE locktype = 'advisory' AND granted")
    [ -n "$port" ] && ss -tnpH "sport = :$port" | grep -o 'pid=[0-9]*' | cut -d= -f2
}
another_writer() { new=$(writer) && [ "$new" != "$1" ]; }
now() { date +%s%3N; }
broken() { sql -c "INSERT INTO breaks VALUES ($1, $2)"; } # <just before it> <when it was broken>

kill_the_writer() {
    for _ in 1 2; do
        killed=$(writer)
        started=$(now)
        kill -9 "$killed"
        broken "$started" "$(now)"
        until_true another_writer "$killed"
        for port in 9190 9191; do
            [ "${pids[$port]}" != "$killed" ] || start ledger-service "$port" ledger_service
        done
        sleep 3
    done
}

cut_the_connection() {
    for _ in 1 2 3 4 5; do
        until_true writer
        sleep 2
        started=$(now)
        cut=$(sql -c "SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND granted")
        [ "$cut" = t ] || fail 'no connection was cut'
        broken "$started" "$(now)"
    done
}

stop_the_database() {
    started=$(now)
    docker kill "$SERVER" > /dev/null
    stopped=$(now)
    sleep 10
    docker start "$SERVER" > /dev/null
    until_true sql -c 'SELECT 1'
    broken "$started" "$stopped"
}

check() {
    sql < load/wrong_answers.sql && sql < ledger-service/src/testFixtures/resources/wrong_books.sql
}

run() { # <name> <payments> <callers> <readers> <bad requests> [what breaks] [how many times]
    sql -c 'TRUNCATE told, breaks'
    duration=$DURATION
    [ -z "${6:-}" ] || duration=40s
    : > "$OUT/$1.tsv"
    docker run --rm --name "$CLIENTS" --network host --memory 2g --user "$(id -u)" -v "$PWD/load:/load:ro" -v "$OUT:/out" \
        -v "$PWD/ledger-api/src/main/proto:/proto:ro" -e NAME="$1" -e PAYMENTS="$2" -e CALLERS="$3" -e READERS="$4" \
        -e BAD_REQUESTS="$5" -e DURATION="$duration" "$K6" run --quiet --log-format raw --console-output "/out/$1.tsv" /load/callers.js \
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
        [ "$(sql -c 'SELECT count(*) FROM breaks')" = "$7" ] || fail "$1 did not break $7 times"
        idle=$(sql < load/breaks_without_load.sql) || fail "the check of what broke in $1 did not run"
        [ -z "$idle" ] || fail "$1 broke something while nobody paid"
    fi
    problems=$(check) || fail "the check of $1 did not run"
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
until_true writer

# Not in the report: the first calls are slow, because Java has not compiled the code yet.
run warm_up through_a_bank "$CALLERS" 100 false

cat > "$OUT/report.md" <<'TABLE'
| Case | What | Answers | In a second | 95% within, ms | Later than 200 ms | More than one call | Longest wait, ms | Longest pause, ms |
|---|---|---|---|---|---|---|---|---|
TABLE
for payments in one_currency two_currencies through_a_bank; do
    run "$payments" "$payments" "$CALLERS" 0 false
    run "${payments}_and_reads" "$payments" "$CALLERS" 100 false
done
# How many payments of a run were saved in a transaction of their own. After a batch failed, each is saved that way.
saved_alone() { # <name>
    sql -c "WITH alone AS (SELECT xmin::text FROM ledger_transactions WHERE starts_with(client_id, '$1_')
                           GROUP BY xmin::text HAVING count(DISTINCT client_id) = 1) SELECT count(*) FROM alone"
}
run without_a_bad_request one_currency 600 0 false
[ "$(saved_alone without_a_bad_request)" -lt 100 ] || fail 'payments are saved one at a time without a reason'
run with_bad_requests one_currency 600 0 true
failed_batch=$(grep -ho '[0-9]* requests were not saved' "$OUT"/ledger-service-*.log | cut -d' ' -f1 | sort -n | tail -n 1 || true)
[ "${failed_batch:-0}" -ge 100 ] || fail "the largest batch with a bad request had ${failed_batch:-0} requests"
[ "$(saved_alone with_bad_requests)" -ge 100 ] || fail 'the payments of a failed batch were not saved one at a time'
run writer_killed through_a_bank "$CALLERS" 0 false kill_the_writer 2
run connection_cut through_a_bank "$CALLERS" 0 false cut_the_connection 5
run database_stopped through_a_bank "$CALLERS" 0 false stop_the_database 1
[ "$(sql -v name=x < load/report.sql | cut -d'|' -f10)" -ge 10000 ] || fail 'the database did not stop for 10 seconds'

tee -a "$OUT/report.md" <<NOTES

The largest batch that failed because of a bad request had $failed_batch requests. Those whose callers still
waited were then saved one at a time.
Each caller waits for its answer before it asks again. So a pause makes at most one answer of each caller late.
NOTES

# The check itself must find each of these: a lost payment, a wrong amount, a missing fee, one movement too many, another
# receiver, and a wrong balance.
delete_samples() {
    sql -c "DELETE FROM ledger_entries USING ledger_transactions movement WHERE movement.id = ledger_transaction_id AND client_id LIKE 'sample%'" \
        -c "DELETE FROM ledger_transactions WHERE client_id LIKE 'sample%'"
}
found() { # <problem> <change of the data>
    delete_samples
    sql -c 'TRUNCATE told' -c "INSERT INTO told VALUES ('pay', 'sample', 'customer_1', 'customer_2', 0, 0, 1, 'OUTCOME_RECORDED'),
                                                       ('send', 'sample_bank', 'customer_1', 'Bob', 0, 0, 1, 'OUTCOME_RECORDED')" -c "
        INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency)
        VALUES ('TRANSFER', 'sample', 'customer_1', 'customer_2', 10.00, 'USD', 'USD'), ('TRANSFER', 'sample', 'customer_1', 'fee_income', 0.10, 'USD', 'USD'),
               ('TRANSFER', 'sample_bank', 'customer_1', 'in_transit', 10.00, 'USD', 'USD'), ('TRANSFER', 'sample_bank', 'customer_1', 'fee_income', 0.10, 'USD', 'USD')" -c "
        INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
        SELECT movement.id, 'customer_1', bob.id, 'sample', -10.00, 'USD' FROM ledger_transactions movement CROSS JOIN accounts bob
        WHERE movement.client_id = 'sample_bank' AND movement.to_account_id = 'in_transit' AND bob.name = 'Bob'"
    [ -z "$(sql < load/wrong_answers.sql)" ] || fail 'the check does not accept payments that are right'
    sql -c "$2"
    [ -n "$(sql < load/wrong_answers.sql)" ] || fail "the check does not find $1"
}
found 'a lost payment' "DELETE FROM ledger_transactions WHERE client_id = 'sample'"
found 'a wrong amount' "UPDATE ledger_transactions SET amount = 1 WHERE client_id = 'sample' AND to_account_id = 'customer_2'"
found 'a missing fee' "DELETE FROM ledger_transactions WHERE client_id = 'sample' AND to_account_id = 'fee_income'"
found 'one movement too many' "INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency)
    VALUES ('TRANSFER', 'sample', 'in_transit', 'customer_1', 10.00, 'USD', 'USD')"
found 'another receiver' "UPDATE ledger_entries SET other_account_id = 'customer_2' WHERE description = 'sample'"
sql -c "TRUNCATE breaks" -c "INSERT INTO breaks VALUES (100, 200)"
[ -n "$(sql < load/breaks_without_load.sql)" ] || fail 'the check does not find a break while nobody paid'
delete_samples
[ -z "$(sql < ledger-service/src/testFixtures/resources/wrong_books.sql)" ] || fail 'the check does not accept books that are right'
sql -c "UPDATE balances SET balance = balance + 1 WHERE account_id = 'customer_1' AND currency = 'USD'"
[ -n "$(sql < ledger-service/src/testFixtures/resources/wrong_books.sql)" ] || fail 'the check does not find a wrong balance'
echo 'All answers and balances are right.'
