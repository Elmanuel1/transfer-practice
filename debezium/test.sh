#!/usr/bin/env bash
# Runs Debezium between PostgreSQL and Kafka, and breaks each of them. Fails when a transfer that waits is not told to Kafka,
# or when the ledger does not have each payment once at the end. Needs Linux, Docker and Java 25.
# With "bank" it reads the database of a bank proxy, and fails when a changed payment is not told.
set -euo pipefail
cd "$(dirname "$0")/.."

POSTGRES=postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
FIRST=debezium-test-postgres
SECOND=debezium-test-standby
BROKER=debezium-test-kafka
DEBEZIUM=debezium-test
FIRST_PORT=55432
SECOND_PORT=55433
OUT=$PWD/build/debezium
apps=()
# shellcheck source=load/wait.sh
source load/wait.sh
# shellcheck source=debezium/common.sh
source debezium/common.sh

READS=${1:-transfers}
case $READS in
    transfers) TABLE=transfers COLUMN=waiting_for VALUE=PAY ;;
    bank)
        TABLE=payments COLUMN=status VALUE=PENDING SLOT=payment_status TOPIC_PREFIX=partner
        DEBEZIUM_SETTINGS=(-e DATABASE_NAME=bank -e PUBLICATION=payment_status -e TABLE=public.payments
            -e "COLUMNS=public.payments.id,public.payments.status" -e SLOT="$SLOT" -e TOPIC_PREFIX="$TOPIC_PREFIX")
        ;;
    *) fail "it reads transfers or bank, and not $READS" ;;
esac
TOPIC=$TOPIC_PREFIX.public.$TABLE

# The server that takes writes.
SERVER=$FIRST
PORT=$FIRST_PORT

sql_on() { docker exec -i "$1" psql -h 127.0.0.1 -p "$2" -U postgres -d "$READS" -v ON_ERROR_STOP=1 -qtA "${@:3}"; }
sql() { sql_on "$SERVER" "$PORT" "$@"; }
standby() { sql_on "$SECOND" "$SECOND_PORT" "$@"; }
is_true() { [ "$(sql -c "$1")" = t ]; }
is_true_on_standby() { [ "$(standby -c "$1")" = t ]; }
set_on_server() { sql -c "ALTER SYSTEM SET $1" -c 'SELECT pg_reload_conf()' > /dev/null; }
case_is() { echo "--- $(date +%T) $*"; }

stop_all() {
    status=$?
    [ "$status" = 0 ] || { messages; docker logs "$DEBEZIUM" 2>&1 | tail -n 60; tail -n 60 "$OUT"/*.log; } || true
    [ "${#apps[@]}" = 0 ] || kill "${apps[@]}" 2> /dev/null || true
    docker rm -fv "$DEBEZIUM" "$BROKER" "$FIRST" "$SECOND" > /dev/null 2>&1 || true
    docker volume rm "$SECOND" > /dev/null 2>&1 || true
}
trap stop_all EXIT

start_app() { # <app> <database> [setting...]
    # The one with its version, and not the plain one.
    SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PORT/$2" SPRING_DATASOURCE_USERNAME=postgres \
        java -Xmx512m -jar "$(ls "$1"/build/libs/"$1"-*[0-9].jar)" --management.otlp.metrics.export.enabled=false "${@:3}" > "$OUT/$1.log" 2>&1 &
    apps+=($!)
}

run_debezium() { start_debezium "$@"; until_true slot_is_used; }
standby_has_slot() {
    is_true_on_standby "SELECT synced AND NOT temporary AND invalidation_reason IS NULL FROM pg_replication_slots WHERE slot_name = '$SLOT'"
}
until_debezium_fails() {
    until_true is_stopped
    [ "$(docker inspect -f '{{.State.ExitCode}}' "$DEBEZIUM")" = 1 ] || fail 'Debezium stopped without an error'
}
gave_up_waiting() { grep -q 'Read timed out' <<< "$(docker logs "$DEBEZIUM" 2>&1)"; }
is_stopped() { [ "$(docker inspect -f '{{.State.Running}}' "$DEBEZIUM")" = false ]; }

messages() {
    docker exec "$BROKER" /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:59092 --topic "$TOPIC" \
        --partition 0 --offset earliest --timeout-ms 3000 2> /dev/null
}
messages_of() { messages | grep "\"$1\"" || true; }
was_told() { [ -n "$(messages_of "$1")" ]; }

save() { # <id of a new row that has to be told>
    sql -v id="$1" > /dev/null < "debezium/save_$READS.sql"
}
save_again() { sql -c "UPDATE $TABLE SET $COLUMN = $COLUMN WHERE id = '$1'"; }
# About 60 MB of log, from a database that Debezium does not read.
fill_the_log() {
    docker exec "$SERVER" psql -h 127.0.0.1 -p "$PORT" -U postgres -d busy -v ON_ERROR_STOP=1 -qc \
        "DROP TABLE IF EXISTS noise; CREATE TABLE noise AS SELECT repeat(md5(n::text), 10) FROM generate_series(1, 150000) n" -c CHECKPOINT
}

rm -rf "$OUT"
mkdir -p "$OUT"
[ "$READS" = bank ] || ./gradlew --quiet :transfer-consumer:bootJar :ledger-service:bootJar
docker build --quiet -t tables -f flyway/Dockerfile "flyway/$READS" > /dev/null
[ "$READS" = bank ] || docker build --quiet -t ledger-migrations -f flyway/Dockerfile flyway/ledger > /dev/null
docker build --quiet -t debezium debezium > /dev/null

docker run -d --name "$FIRST" --network host --memory 1g -e POSTGRES_HOST_AUTH_METHOD=trust -e POSTGRES_DB="$READS" "$POSTGRES" \
    -p "$FIRST_PORT" -c listen_addresses=127.0.0.1 -c wal_level=logical > /dev/null
until_true sql -c 'SELECT 1'
docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$FIRST_PORT/$READS" -e FLYWAY_USER=postgres tables > /dev/null
[ "$READS" = bank ] || sql < core/src/testFixtures/resources/db/testdata/V1000__add_test_customers.sql
sql -c 'CREATE DATABASE busy' -c 'CREATE ROLE debezium LOGIN REPLICATION CONNECTION LIMIT 4' -c 'GRANT SELECT (id, '"$COLUMN) ON $TABLE TO debezium"
docker exec "$FIRST" sed -i \
    "1i host $READS debezium all trust\nhost all,replication debezium all reject" /var/lib/postgresql/data/pg_hba.conf
sql -c 'SELECT pg_reload_conf()' > /dev/null

start_kafka
make_topic "$TOPIC"
run_debezium
curl -fsS --retry 30 --retry-all-errors --retry-delay 1 http://127.0.0.1:8080/q/health/ready > /dev/null

case_is 'the user of Debezium cannot copy the whole server'
copied=$(docker exec "$FIRST" pg_basebackup -h 127.0.0.1 -p "$FIRST_PORT" -U debezium -D /tmp/copy 2>&1) && fail 'it copied the server'
grep -q 'pg_hba.conf rejects' <<< "$copied" || fail "it was refused for another reason: $copied"

case_is 'the user of Debezium cannot reach another database'
reached=$(docker exec "$FIRST" psql -h 127.0.0.1 -p "$FIRST_PORT" -U debezium -d busy -c 'SELECT 1' 2>&1) && fail 'it reached the database'
grep -q 'pg_hba.conf rejects' <<< "$reached" || fail "it was refused for another reason: $reached"

case_is 'each saved row is a message with two columns'
save columns
save_again columns
sql -c "UPDATE $TABLE SET reason_code = NULL WHERE id = 'columns'"
until_true was_told columns
sleep 2
[ "$(messages_of columns)" = "$(printf "{\"id\":\"columns\",\"$COLUMN\":\"$VALUE\"}\n%.0s" 1 2 3)" ] || fail "the messages are: $(messages)"

case_is 'a message that an app writes to the log itself is not told, and the next row is'
sql -c "SELECT pg_logical_emit_message(true, 'standby-mark', '')" > /dev/null
save after_mark
until_true was_told after_mark
[ "$(messages | tail -n 1)" = "{\"id\":\"after_mark\",\"$COLUMN\":\"$VALUE\"}" ] || fail "the messages are: $(messages)"
[ "$(messages | wc -l)" = 4 ] || fail "the messages are: $(messages)"
# Told, it would need a topic that is not there, and Debezium would stop.
! is_stopped || fail 'Debezium needed a restart'

case_is 'a row that is saved while Debezium is dead'
docker kill "$DEBEZIUM" > /dev/null
save dead
run_debezium
until_true was_told dead

case_is 'a row that is saved after PostgreSQL crashed under a running Debezium'
docker kill "$FIRST" > /dev/null
docker start "$FIRST" > /dev/null
until_true sql -c 'SELECT 1'
save crashed
until_true was_told crashed
! is_stopped || fail 'Debezium needed a restart'

case_is 'a row that is saved after PostgreSQL gave no answer for a while, and no connection closed'
docker pause "$FIRST" > /dev/null
until_true gave_up_waiting
docker unpause "$FIRST" > /dev/null
save frozen
until_true was_told frozen
! is_stopped || fail 'Debezium needed a restart'

case_is 'a row that is saved while Kafka is away for 25 seconds'
docker stop "$BROKER" > /dev/null
save short
sleep 25
docker start "$BROKER" > /dev/null
until_true was_told short
! is_stopped || fail 'Debezium needed a restart'

case_is 'a row that is saved while Kafka is away for longer than the producer waits'
run_debezium debezium.sink.kafka.producer.delivery.timeout.ms=6000 debezium.sink.kafka.producer.request.timeout.ms=3000 \
    debezium.sink.kafka.producer.max.block.ms=6000
docker stop "$BROKER" > /dev/null
save long
until_debezium_fails
docker start "$BROKER" > /dev/null
run_debezium
until_true was_told long

case_is 'the slot moves on while only another database is busy'
fill_the_log
busy_until=$(sql -c 'SELECT pg_current_wal_lsn()')
until_true is_true "SELECT restart_lsn >= '$busy_until' FROM pg_replication_slots WHERE slot_name = '$SLOT'"

case_is 'without its setting the slot stays behind'
run_debezium debezium.source.lsn.flush.mode=connector
fill_the_log
busy_until=$(sql -c 'SELECT pg_current_wal_lsn()')
sleep 45
slot_is_used || fail 'Debezium does not read'
moved_on=$(sql -c "SELECT restart_lsn >= '$busy_until' FROM pg_replication_slots WHERE slot_name = '$SLOT'")
[ "$moved_on" = f ] || fail 'the setting changes nothing'

case_is 'a slot that is lost, and made again'
docker stop "$DEBEZIUM" > /dev/null
set_on_server "max_slot_wal_keep_size = '32MB'"
save lost
fill_the_log
fill_the_log
until_true is_true "SELECT wal_status = 'lost' FROM pg_replication_slots WHERE slot_name = '$SLOT'"
start_debezium
until_debezium_fails
grep -q 'has been invalidated' <<< "$(docker logs "$DEBEZIUM" 2>&1)" || fail 'Debezium does not say that its slot is lost'
sql -c "SELECT pg_drop_replication_slot('$SLOT')" > /dev/null
run_debezium
save after_lost
until_true was_told after_lost
! was_told lost || fail 'the lost slot had the row after all'
save_again lost
until_true was_told lost
set_on_server 'max_slot_wal_keep_size = -1'

case_is 'a standby has the slot'
sql -c "SELECT pg_create_physical_replication_slot('standby', true)" > /dev/null
docker run --rm --user postgres --network host -v "$SECOND:/var/lib/postgresql/data" "$POSTGRES" \
    pg_basebackup -d "host=127.0.0.1 port=$FIRST_PORT user=postgres dbname=$READS" -S standby -D /var/lib/postgresql/data --write-recovery-conf --checkpoint=fast
docker run -d --name "$SECOND" --network host --memory 1g -v "$SECOND:/var/lib/postgresql/data" "$POSTGRES" -p "$SECOND_PORT" \
    -c listen_addresses=127.0.0.1 -c wal_level=logical -c hot_standby_feedback=on -c sync_replication_slots=on > /dev/null
set_on_server "synchronized_standby_slots = 'standby'"
save before_takeover
until_true was_told before_takeover
until_true standby_has_slot

case_is 'Debezium sends nothing that the standby does not have'
docker stop "$SECOND" > /dev/null
save without_standby
sleep 10
slot_is_used || fail 'Debezium does not read'
! was_told without_standby || fail 'it was sent before the standby had it'
docker start "$SECOND" > /dev/null
until_true was_told without_standby

case_is 'a standby takes over, and has the slot'
until_true standby_has_slot
docker stop "$DEBEZIUM" > /dev/null
save during_takeover
until_true is_true_on_standby "SELECT count(*) = 1 FROM $TABLE WHERE id = 'during_takeover'"
docker kill "$FIRST" > /dev/null
SERVER=$SECOND
PORT=$SECOND_PORT
sql -c 'SELECT pg_promote()' > /dev/null
run_debezium
until_true was_told during_takeover

if [ "$READS" = bank ]; then
    echo 'All cases passed'
    exit
fi

case_is 'each transfer that waits is paid once'
ledger() { docker exec -i "$SERVER" psql -h 127.0.0.1 -p "$PORT" -U postgres -d ledger -v ON_ERROR_STOP=1 -qtA "$@"; }
sql -c 'CREATE DATABASE ledger'
docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$PORT/ledger" -e FLYWAY_USER=postgres ledger-migrations > /dev/null
ledger <<'SQL'
INSERT INTO accounts (id, kind) VALUES ('acc_1', 'CUSTOMER'), ('acc_2', 'CUSTOMER');
INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('acc_1', 'USD', 1000, 1000), ('acc_2', 'USD', 50, 50);
SQL
start_app ledger-service ledger
until_true grep -q 'This instance is the writer' "$OUT/ledger-service.log"
# It only records, so nothing answers for the reader.
start_app transfer-consumer transfers --spring.kafka.bootstrap-servers=127.0.0.1:59092 --retries.topics.copies=1 --retries.topics.min-copies-in-sync=1 \
    --ledger.client.writer-target=static://127.0.0.1:9090 --ledger.client.reader-target=static://127.0.0.1:1
save paid_at_once
until_true is_true "SELECT count(*) = 13 AND bool_and(status = 'COMPLETED' AND waiting_for IS NULL) FROM transfers"
[ "$(ledger -c 'SELECT count(*) = 13 AND count(DISTINCT client_id) = 13 FROM ledger_transactions')" = t ] || fail 'the ledger does not have each payment once'
[ "$(ledger -c "SELECT balance = 63 FROM balances WHERE account_id = 'acc_2'")" = t ] || fail 'the receiver has another balance'
echo 'All cases passed'
