#!/usr/bin/env bash
# Runs Debezium between PostgreSQL and Kafka, and breaks each of them. Fails when a transfer that waits is not told to Kafka,
# or when the ledger does not have each payment once at the end. Needs Linux, Docker and Java 25.
# With "bank" it reads the database of a bank proxy, and fails when a changed payment is not told.
set -euo pipefail
cd "$(dirname "$0")/.."

POSTGRES=postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
FIRST=debezium-test-postgres
SECOND=debezium-test-standby
SMALL=debezium-test-small
PROXY=debezium-test-toxiproxy
BROKER=debezium-test-kafka
DEBEZIUM=debezium-test
FIRST_PORT=55432
SECOND_PORT=55433
SMALL_PORT=55434
PROXY_PORT=55435
OUT=$PWD/build/debezium
apps=()
# shellcheck source=load/wait.sh
source load/wait.sh
# shellcheck source=debezium/common.sh
source debezium/common.sh

READS=${1:-transfers}
case $READS in
    transfers) TABLE=transfers COLUMN=waiting_for VALUE=PAY ;;
    bank) TABLE=payments COLUMN=status VALUE=PENDING && read_a_bank ;;
    *) fail "it reads transfers or bank, and not $READS" ;;
esac
TOPIC=$TOPIC_PREFIX.public.$TABLE

# The server that takes writes.
SERVER=$FIRST
PORT=$FIRST_PORT
STANDBY=$SECOND
STANDBY_PORT=$SECOND_PORT
saved=0

sql_on() { docker exec -i "$1" psql -h 127.0.0.1 -p "$2" -U postgres -d "$READS" -v ON_ERROR_STOP=1 -qtA "${@:3}"; }
sql() { sql_on "$SERVER" "$PORT" "$@"; }
standby() { sql_on "$STANDBY" "$STANDBY_PORT" "$@"; }
is_true() { [ "$(sql -c "$1")" = t ]; }
is_true_on_standby() { [ "$(standby -c "$1")" = t ]; }
set_on_server() { sql -c "ALTER SYSTEM SET $1" -c 'SELECT pg_reload_conf()' > /dev/null; }
case_is() { echo "--- $(date +%T) $*"; }

stop_all() {
    status=$?
    [ "$status" = 0 ] || { messages; docker logs "$DEBEZIUM" 2>&1 | tail -n 60; tail -n 60 "$OUT"/*.log; } || true
    [ "${#apps[@]}" = 0 ] || kill "${apps[@]}" 2> /dev/null || true
    docker rm -fv "$DEBEZIUM" "$BROKER" "$FIRST" "$SECOND" "$SMALL" "$PROXY" > /dev/null 2>&1 || true
    docker volume rm "$FIRST" "$SECOND" > /dev/null 2>&1 || true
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
    saved=$((saved + 1))
    sql -v id="$1" > /dev/null < "debezium/save_$READS.sql"
}
save_again() { sql -c "UPDATE $TABLE SET $COLUMN = $COLUMN WHERE id = '$1'"; }
new_slot() {
    docker stop "$DEBEZIUM" > /dev/null
    until_true is_true "SELECT NOT active FROM pg_replication_slots WHERE slot_name = '$SLOT'"
    sql -c "SELECT pg_drop_replication_slot('$SLOT')" > /dev/null
    run_debezium
}
SHORT_LIMITS=(debezium.sink.kafka.producer.delivery.timeout.ms=6000 debezium.sink.kafka.producer.request.timeout.ms=3000
    debezium.sink.kafka.producer.max.block.ms=6000)

start_standby() { # <on when it gets the slot of Debezium too, or off>
    sql -c "SELECT pg_create_physical_replication_slot('standby', true)" > /dev/null
    docker run --rm --user postgres --network host -v "$STANDBY:/var/lib/postgresql/data" "$POSTGRES" \
        pg_basebackup -d "host=127.0.0.1 port=$PORT user=postgres dbname=$READS" -S standby -D /var/lib/postgresql/data --write-recovery-conf --checkpoint=fast
    docker run -d --name "$STANDBY" --network host --memory 1g -v "$STANDBY:/var/lib/postgresql/data" "$POSTGRES" -p "$STANDBY_PORT" \
        -c listen_addresses=127.0.0.1 -c wal_level=logical -c hot_standby_feedback=on -c sync_replication_slots="$1" > /dev/null
}
standby_takes_over() {
    docker kill "$SERVER" > /dev/null
    SERVER=$STANDBY
    PORT=$STANDBY_PORT
    sql -c 'SELECT pg_promote()' > /dev/null
}

# A server with 700 MB of disk, and a slot that nobody reads.
small() { docker exec "$SMALL" psql -h 127.0.0.1 -p "$SMALL_PORT" -U postgres -v ON_ERROR_STOP=1 -qtA "$@"; }
start_small() { # <max_slot_wal_keep_size>
    docker rm -fv "$SMALL" > /dev/null 2>&1 || true
    docker run -d --name "$SMALL" --network host --memory 2g --tmpfs /var/lib/postgresql/data:size=700m -e POSTGRES_HOST_AUTH_METHOD=trust \
        "$POSTGRES" -p "$SMALL_PORT" -c listen_addresses=127.0.0.1 -c wal_level=logical -c max_wal_size=64MB -c min_wal_size=32MB \
        -c max_slot_wal_keep_size="$1" > /dev/null
    until_true small -c 'SELECT 1'
    small -c "SELECT pg_create_logical_replication_slot('waiting_transfers', 'pgoutput')" -c 'CREATE TABLE payments (id INT)' > /dev/null
}
# About 900 MB of log and nothing else, in 15 parts, with a payment after each.
write_more_than_the_disk_has() {
    for part in {1..15}; do
        small -c "SELECT count(pg_logical_emit_message(true, 'noise', repeat('x', 1000000))) FROM generate_series(1, 60)" \
            -c CHECKPOINT -c "INSERT INTO payments VALUES ($part)" > /dev/null || return 1
    done
}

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
sql -c "SELECT pg_logical_emit_message(true, 'standby-wait', '')" > /dev/null
save after_wait
until_true was_told after_wait
[ "$(messages | tail -n 1)" = "{\"id\":\"after_wait\",\"$COLUMN\":\"$VALUE\"}" ] || fail "the messages are: $(messages)"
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
run_debezium "${SHORT_LIMITS[@]}"
docker stop "$BROKER" > /dev/null
save long
until_debezium_fails
docker start "$BROKER" > /dev/null
run_debezium
until_true was_told long

case_is 'without the topic for heartbeats Debezium stops, and it goes on once the topic is there'
docker stop "$DEBEZIUM" > /dev/null
docker exec "$BROKER" /opt/kafka/bin/kafka-topics.sh --bootstrap-server 127.0.0.1:59092 --delete --topic "__debezium-heartbeat.$TOPIC_PREFIX"
start_debezium "${SHORT_LIMITS[@]}"
until_debezium_fails
save without_heartbeat_topic
until_true make_topic "__debezium-heartbeat.$TOPIC_PREFIX"
run_debezium
until_true was_told without_heartbeat_topic

case_is 'a row that is saved after the table got another column'
sql -c "ALTER TABLE $TABLE ADD COLUMN added TEXT"
save another_column
until_true was_told another_column
[ "$(messages_of another_column)" = "{\"id\":\"another_column\",\"$COLUMN\":\"$VALUE\"}" ] || fail 'the message has other columns'
sql -c "ALTER TABLE $TABLE DROP COLUMN added"

# The publication has the name of the slot.
case_is 'a row that is saved while the publication does not have the table'
sql -c "ALTER PUBLICATION $SLOT DROP TABLE $TABLE"
save not_published
sql -c "ALTER PUBLICATION $SLOT ADD TABLE $TABLE (id, $COLUMN)"
save published_again
until_true was_told published_again
! was_told not_published || fail 'it was sent without the publication'
! is_stopped || fail 'Debezium stopped'
save_again not_published
until_true was_told not_published

case_is 'a row that is saved while there is no publication'
sql -c "DROP PUBLICATION $SLOT"
save no_publication
sql -c "CREATE PUBLICATION $SLOT FOR TABLE $TABLE (id, $COLUMN) WITH (publish = 'insert, update')"
save new_publication
sleep 20
# It runs and tries again for ever, because the log has rows from the time without a publication.
! is_stopped || fail 'Debezium stopped'
! was_told new_publication || fail 'Debezium did not need a new slot'
grep -q "publication \"$SLOT\" does not exist" <<< "$(docker logs "$SERVER" 2>&1)" || fail 'PostgreSQL does not say why'
new_slot
save_again no_publication
save_again new_publication
until_true was_told no_publication
until_true was_told new_publication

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
start_standby on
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
standby_takes_over
run_debezium
until_true was_told during_takeover

case_is 'a standby without the slot takes over while Debezium runs, and Debezium stops'
docker rm -fv "$FIRST" > /dev/null
STANDBY=$FIRST
STANDBY_PORT=$FIRST_PORT
start_standby off
docker run -d --name "$PROXY" --network host --memory 256m "$TOXIPROXY" -host=127.0.0.1 > /dev/null
toxiproxy POST '' --json "{\"name\": \"database\", \"listen\": \"127.0.0.1:$PROXY_PORT\", \"upstream\": \"127.0.0.1:$PORT\"}"
DATABASE_PORT=$PROXY_PORT run_debezium
save before_second_takeover
until_true was_told before_second_takeover
toxiproxy POST /database --json '{"enabled": false}'
save in_no_slot
until_true is_true_on_standby "SELECT count(*) = 1 FROM $TABLE WHERE id = 'in_no_slot'"
standby_takes_over
toxiproxy POST /database --json "{\"upstream\": \"127.0.0.1:$PORT\", \"enabled\": true}"
until_true is_stopped
docker logs "$DEBEZIUM" 2>&1 | grep 'Last recorded offset is no longer available on the server' > /dev/null || fail 'it stopped for another reason'
run_debezium
save after_second_takeover
until_true was_told after_second_takeover
! was_told in_no_slot || fail 'the new slot had the row after all'
sql -c "UPDATE $TABLE SET $COLUMN = $COLUMN"
until_true was_told in_no_slot

if [ "$READS" = bank ]; then
    echo 'All cases passed'
    exit
fi

case_is 'without a limit, the log of a slot that nobody reads fills the disk, and nothing can be saved'
start_small -1
! write_more_than_the_disk_has 2> /dev/null || fail 'the disk is not full'
grep -q 'No space left on device' <<< "$(docker logs "$SMALL" 2>&1)" || fail 'it stopped for another reason'
! small -c 'INSERT INTO payments VALUES (0)' 2> /dev/null || fail 'it can still save'

case_is 'with a limit, PostgreSQL gives up the slot, and saves everything'
start_small 100MB
write_more_than_the_disk_has 2> /dev/null || fail 'PostgreSQL could not save'
[ "$(small -c 'SELECT count(*) FROM payments')" = 15 ] || fail 'a payment is gone'
[ "$(small -c 'SELECT wal_status FROM pg_replication_slots')" = lost ] || fail 'the slot is not lost'
docker rm -fv "$SMALL" > /dev/null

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
# It only records, so nothing answers for the reader, and no transfer goes to a bank.
start_app transfer-consumer transfers --spring.kafka.bootstrap-servers=127.0.0.1:59092 --retries.topics.copies=1 --retries.topics.min-copies-in-sync=1 \
    --ledger.client.writer-target=static://127.0.0.1:9090 --ledger.client.reader-target=static://127.0.0.1:1 \
    --bank-client.partner-target=static://127.0.0.1:1 --bank-client.north-target=static://127.0.0.1:1
save paid_at_once
until_true is_true "SELECT count(*) = $saved AND bool_and(status = 'COMPLETED' AND waiting_for IS NULL) FROM transfers"
[ "$(ledger -c "SELECT count(*) = $saved AND count(DISTINCT client_id) = $saved FROM ledger_transactions")" = t ] || fail 'the ledger does not have each payment once'
[ "$(ledger -c "SELECT balance = $((50 + saved)) FROM balances WHERE account_id = 'acc_2'")" = t ] || fail 'the receiver has another balance'
echo 'All cases passed'
