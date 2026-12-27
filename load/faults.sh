#!/usr/bin/env bash
# Runs every app while customers pay at a fixed rate, breaks one thing, and repairs it. Fails when a transfer has a wrong end, when the
# ledger moved other money than it says, or when the apps do not recover by themselves. Needs Linux, Docker and Java 25.
# With the name of a fault it runs that one, and without one it runs all of them. "list" prints their names as JSON.
set -euo pipefail
cd "$(dirname "$0")/.."

FAULTS=(none ledger_killed answers_late ledger_reader_killed kafka_killed debezium_killed redis_killed database_killed
    transfer_service_killed transfer_consumer_killed confirmed_late)

if [ "${1:-}" = list ]; then
    printf '%s\n' "${FAULTS[@]}" | jq -cnR '[inputs]'
    exit
fi
if [ $# = 0 ]; then
    failed=()
    for fault in "${FAULTS[@]}"; do load/faults.sh "$fault" || failed+=("$fault"); done
    [ "${#failed[@]}" = 0 ] || { echo "FAILED: ${failed[*]}" >&2; exit 1; }
    exit
fi

FAULT=$1
OUT=$PWD/build/faults/$FAULT
# shellcheck source=load/common.sh
source load/common.sh
[[ " ${FAULTS[*]} " = *" $FAULT "* ]] || fail "there is no fault $FAULT"

REDIS=redis:8-alpine@sha256:7c001f908c1ff6b7cb87fabf75dce17abea4de0f4a4a1e26d94a43a7c2a4ddb2
TOXIPROXY=ghcr.io/shopify/toxiproxy:2.13.0@sha256:5d3dae09bc185dcc5ff6cf43abf6062a4a720aff0c4306a471e773acdcd107aa
BROKER=faults-kafka
DEBEZIUM=faults-debezium
CACHE=faults-redis
PROXY=faults-toxiproxy
containers+=("$BROKER" "$DEBEZIUM" "$CACHE" "$PROXY")
# shellcheck source=debezium/common.sh
source debezium/common.sh

# New transfers in a second, how long they are asked for, and how long the fault lasts.
NORMAL_RATE=20
DURATION=100s
FAULT_SECONDS=20
# After the repair, every transfer from before it must be done within this time.
RECOVERY_SECONDS=120
if [ "$FAULT" = confirmed_late ]; then
    NORMAL_RATE=5
    DURATION=460s
    # Longer than manual-confirm.take-money-limit below, the shortest that the apps accept.
    FAULT_SECONDS=320
fi
RATE=${RATE:-$NORMAL_RATE}

transfers() { sql -d transfers "$@"; }
is_true_of_transfers() { [ "$(transfers -c "$1")" = t ]; }

# The same settings as in production, but it waits for less long before it tries again and before it asks what became of a request.
starts=0
start_app() { # <app>
    local settings=(--management.otlp.metrics.export.enabled=false)
    case $1 in
        transfer-service) settings+=(--server.port=8081) ;;
        transfer-consumer) settings+=(--retries.topics.copies=1 --retries.topics.min-copies-in-sync=1 "--transfer-consumer.retry-delays=2s,5s"
            --manual-confirm.take-money-limit=5m) ;;
        scheduler) settings+=(--manual-confirm.every=5s --manual-confirm.after=15s --manual-confirm.take-money-limit=5m) ;;
    esac
    starts=$((starts + 1))
    local log=$OUT/$1-$starts.log
    SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PORT/transfers" SPRING_DATASOURCE_USERNAME=postgres \
        SPRING_DATA_REDIS_URL=redis://127.0.0.1:56379 SPRING_KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:59092 \
        LEDGER_CLIENT_WRITER_TARGET=static://127.0.0.1:19090 LEDGER_CLIENT_READER_TARGET=static://127.0.0.1:9091 \
        java -Xmx384m -jar "$(ls "$1"/build/libs/"$1"-*[0-9].jar)" "${settings[@]}" > "$log" 2>&1 &
    pids[$1]=$!
    until_true grep -q 'Started .*Application in' "$log"
}
kill_app() { # <app, or port of an app of the ledger>
    kill -9 "${pids[$1]}"
    wait "${pids[$1]}" 2> /dev/null || true
}

# A bank tells of each payment that it has. It tells everything twice, at the same moment, and again until we have it.
run_the_bank() {
    # Its calls fail while the database or transfer-service is down, and when there is nothing to tell.
    set +e
    while true; do
        transfers < load/bank_events.sql > "$OUT/bank.curl" 2> /dev/null
        curl --silent --parallel --config "$OUT/bank.curl" 2> /dev/null
        sleep 1
    done
}

toxiproxy() { curl --silent --show-error --fail --retry 30 --retry-all-errors --retry-delay 1 -X "$1" "http://127.0.0.1:8474/proxies$2" "${@:3}" > /dev/null; }
# An app waits 200 ms for the ledger. So the ledger moves the money, and the app does not hear of it.
delay_answers() { toxiproxy POST /ledger/toxics --json '{"name": "late", "type": "latency", "stream": "downstream", "attributes": {"latency": 300}}'; }
stop_delaying_answers() { toxiproxy DELETE /ledger/toxics/late; }

# An app saved it there, so the apps use this Redis.
redis_has_a_rate() { [ "$(docker exec "$CACHE" redis-cli -p 56379 EXISTS exchange-rate:USD:EUR)" = 1 ]; }

break_it() {
    case $FAULT in
        none) ;;
        ledger_killed) kill_app 9090 ;;
        answers_late) delay_answers ;;
        ledger_reader_killed) kill_app 9091 ;;
        kafka_killed) docker kill "$BROKER" ;;
        debezium_killed) docker kill "$DEBEZIUM" ;;
        redis_killed) until_true redis_has_a_rate && docker kill "$CACHE" ;;
        database_killed) docker kill "$SERVER" ;;
        transfer_service_killed) kill_app transfer-service ;;
        transfer_consumer_killed) kill_app transfer-consumer ;;
        # Nobody asks again what became of the requests, until it is too late for a new payment.
        confirmed_late) kill_app transfer-consumer && kill_app scheduler && delay_answers && sleep 20 && stop_delaying_answers ;;
    esac > /dev/null
}

repair_it() {
    case $FAULT in
        none) ;;
        ledger_killed) start ledger-service 9090 ledger_service ;;
        answers_late) stop_delaying_answers ;;
        ledger_reader_killed) start ledger-reader 9091 ledger_reader ;;
        kafka_killed) docker start "$BROKER" ;;
        debezium_killed) docker start "$DEBEZIUM" ;;
        redis_killed) docker start "$CACHE" ;;
        database_killed) docker start "$SERVER" ;;
        transfer_service_killed) start_app transfer-service ;;
        transfer_consumer_killed) start_app transfer-consumer ;;
        confirmed_late) start_app transfer-consumer && start_app scheduler ;;
    esac > /dev/null
}

# A fault that changes nothing proves nothing.
check_that_it_is_noticed() {
    case $FAULT in
        ledger_killed | answers_late | kafka_killed | debezium_killed | transfer_consumer_killed | confirmed_late)
            is_true_of_transfers "SELECT count(*) > 20 FROM transfers WHERE waiting_since < now() - INTERVAL '5 seconds'" || fail 'no request waits' ;;
        redis_killed) grep -q 'The cache is down' "$OUT"/transfer-service-*.log || fail 'no quote needed Redis' ;;
    esac
}
check_who_asked_again() {
    asked_again=$(transfers -c 'SELECT count(*) FROM told WHERE asked_again > 0')
    case $FAULT in
        ledger_reader_killed | database_killed | transfer_service_killed) [ "$asked_again" -gt 20 ] || fail "only $asked_again customers had to ask again" ;;
        *) [ "$asked_again" = 0 ] || fail "$asked_again customers had to ask again" ;;
    esac
}

UNFINISHED="(waiting_for IS NOT NULL OR status IN ('PENDING', 'IN_PROGRESS') OR (status = 'SETTLED' AND message = 'returned'))"
EVERY_TRANSFER_IS_DONE="SELECT NOT EXISTS (SELECT FROM transfers JOIN quotes ON quotes.id = transfers.quote_id WHERE $UNFINISHED)"
# A quote is made when a customer begins to ask, and is valid for 30 seconds.
everything_from_before_is_done() { is_true_of_transfers "SELECT NOT EXISTS (SELECT FROM transfers JOIN quotes ON quotes.id = transfers.quote_id
    WHERE $UNFINISHED AND expires_at < to_timestamp($1 / 1000.0) + INTERVAL '30 seconds')"; }
# While the first calls are slow, a request can run out of tries. The scheduler then asks what became of it. A line begins with its time.
errors() { # <when the first calls are over, in milliseconds> <log...>
    awk -v warm="$(date -d "@$(($1 / 1000))" +%FT%T)" '/ ERROR / && !($1 < warm && /DeadLetterPublishingRecovererFactory.* won.t be retried/) {
        print FILENAME ": " $0; found = 1 } END { exit !found }' "${@:2}"
}
until_recovered() {
    local end=$((SECONDS + RECOVERY_SECONDS))
    until everything_from_before_is_done "$repaired" 2> /dev/null; do
        [ "$SECONDS" -lt "$end" ] || fail "transfers are not done $RECOVERY_SECONDS seconds after the repair"
        sleep 0.5
    done
    recovered=$(now)
}

wrong_transfers() { transfers -v too_late="$([ "$FAULT" = confirmed_late ] && echo true || echo false)"; }

build ledger-service ledger-reader exchange-rates transfer-service transfer-consumer scheduler
docker build --quiet -t transfer-migrations -f flyway/Dockerfile flyway/transfers > /dev/null
docker build --quiet -t debezium debezium > /dev/null

start_the_database -c wal_level=logical
sql -c 'CREATE DATABASE transfers'
docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$PORT/transfers" -e FLYWAY_USER=postgres transfer-migrations > /dev/null
transfers < load/faults_setup.sql
start_kafka
docker run -d --name "$CACHE" --network host --memory 256m "$REDIS" --port 56379 --bind 127.0.0.1 > /dev/null
docker run -d --name "$PROXY" --network host --memory 256m "$TOXIPROXY" -host=127.0.0.1 > /dev/null
toxiproxy POST '' --json '{"name": "ledger", "listen": "127.0.0.1:19090", "upstream": "127.0.0.1:9090"}'
start ledger-service 9090 ledger_service
start ledger-reader 9091 ledger_reader
until_true writer
start_app exchange-rates
until_true is_true_of_transfers 'SELECT count(*) > 0 FROM exchange_rates'
# It makes the topic that Debezium sends to.
start_app transfer-consumer
start_debezium
until_true slot_is_used
start_app scheduler
start_app transfer-service
run_the_bank &
pids[bank]=$!

docker run --rm --name "$CLIENTS" --network host --memory 3g --user "$(id -u)" -v "$PWD/load:/load:ro" -v "$OUT:/out" \
    -e RATE="$RATE" -e DURATION="$DURATION" "$K6" run --quiet --log-format raw --console-output /out/told.tsv /load/customers.js \
    > "$OUT/k6.log" 2>&1 &
customers=$!
# The first calls are slow, because Java has not compiled the code yet.
sleep 25
started=$(now)
break_it
broken=$(now)
sleep "$FAULT_SECONDS"
check_that_it_is_noticed
repair_it
repaired=$(now)
until_recovered

wait "$customers" || fail 'k6 failed, or it could not ask at the fixed rate'
until_true is_true_of_transfers "$EVERY_TRANSFER_IS_DONE"
kill "${pids[bank]}"
transfers -c 'COPY told FROM STDIN' < "$OUT/told.tsv"
sql -c 'COPY (SELECT client_id, from_account_id, to_account_id, amount, currency FROM ledger_transactions) TO STDOUT' > "$OUT/ledger.tsv"
transfers -c 'COPY in_ledger FROM STDIN' < "$OUT/ledger.tsv"

{
    echo '| Fault | Answers | 95% within, ms: before | during | after | Longest, ms | Had to ask again | Done after the repair, s |'
    echo '|---|---|---|---|---|---|---|---|'
    transfers -v fault="$FAULT" -v started="$started" -v broken="$broken" -v repaired="$repaired" -v recovered="$recovered" < load/faults_report.sql
} | tee "$OUT/report.md"

is_true_of_transfers "SELECT count(*) FILTER (WHERE asked_at < $started) > 50 AND count(*) FILTER (WHERE asked_at > $repaired) > 50 FROM told" \
    || fail 'too few customers paid before the fault or after it'
problems=$(wrong_transfers < load/wrong_transfers.sql) || fail 'the check of the transfers did not run'
[ -z "$problems" ] || fail "wrong transfers:"$'\n'"$(cut -d'|' -f1,2 <<< "$problems" | sort | uniq -c)"$'\n'"$(sort -u -t'|' -k1,2 <<< "$problems" | head -n 20)"
problems=$(sql < ledger-service/src/testFixtures/resources/wrong_books.sql) || fail 'the check of the books did not run'
[ -z "$problems" ] || fail "the books are wrong: $(head -n 20 <<< "$problems")"
check_who_asked_again
if [ "$FAULT" = confirmed_late ]; then
    is_true_of_transfers "SELECT count(DISTINCT client_id) > 0 FROM transfers JOIN in_ledger ON client_id = transfers.id WHERE reason_code = 'AB03'" \
        || fail 'no money that was taken came back'
fi

if [ "$FAULT" = none ]; then
    ! errors "$started" "$OUT"/*-[0-9]*.log || fail 'an app wrote an error while nothing was broken'
    # The check itself must find each of these.
    finds() { # <problem> <change of the data>
        found=$({ echo "BEGIN; $2;"; cat load/wrong_transfers.sql; echo 'ROLLBACK;'; } | wrong_transfers) || fail "the check of $1 did not run"
        [ -n "$found" ] || fail "the check does not find $1"
    }
    one() { echo "(SELECT transfers.id FROM transfers JOIN quotes ON quotes.id = quote_id WHERE message = '$1' LIMIT 1)"; }
    finds 'a payment that is not in the ledger' "DELETE FROM in_ledger WHERE client_id = $(one inside)"
    finds 'a payment that was taken twice' "INSERT INTO in_ledger SELECT * FROM in_ledger WHERE client_id = $(one inside)"
    finds 'a wrong amount' "UPDATE in_ledger SET amount = 9.19 WHERE client_id = $(one exchange) AND currency = 'EUR'"
    finds 'a fee that did not come back' "DELETE FROM in_ledger WHERE client_id = $(one rejected) AND from_account_id = 'fee_income'"
    finds 'money for a payment that was refused' "INSERT INTO in_ledger VALUES ($(one too_expensive), 'customer_1', 'in_transit', 10, 'USD')"
    finds 'money of an unknown transfer' "INSERT INTO in_ledger VALUES ('unknown', 'customer_1', 'in_transit', 10, 'USD')"
    finds 'a wrong status' "UPDATE transfers SET status = 'RETURNED' WHERE id = $(one settled)"
    finds 'a transfer that still waits' "UPDATE transfers SET waiting_for = 'RETURN', waiting_since = now() WHERE id = $(one settled)"
    finds 'a transfer that is gone' "UPDATE told SET transfer_id = 'gone' WHERE transfer_id = $(one inside)"
    finds 'a transfer that nobody was told of' "DELETE FROM told WHERE transfer_id = $(one inside)"
    finds 'another end than the customer was told' "UPDATE told SET status = 'REJECTED' WHERE transfer_id = $(one inside)"
    finds 'a transfer whose customer was told that the quote has expired' "UPDATE told SET status = 'EXPIRED' WHERE transfer_id = $(one inside)"
    id=$(transfers -c "SELECT $(one inside)")
    finds 'a customer who was told that a new quote has expired' "UPDATE told SET status = 'EXPIRED' WHERE transfer_id = '$id';
        DELETE FROM in_ledger WHERE client_id = '$id'; DELETE FROM transfers WHERE id = '$id'"
    finds 'a refusal of a payment that was made' "UPDATE told SET status = 'TOO_EXPENSIVE' WHERE transfer_id = $(one inside)"
    finds 'a payment of another kind than the customer asked for' "UPDATE told SET kind = 'inside' WHERE transfer_id = $(one settled)"
    finds 'a customer without an answer' "INSERT INTO told VALUES ('inside', 'none', '', 'NO_ANSWER', 0, 0, 1)"
    finds 'a payment that was rejected too late without a reason to' \
        "UPDATE transfers SET status = 'REJECTED', reason_code = 'AB03' WHERE id = $(one settled)"
fi
echo "$FAULT: every transfer has the right end, and the ledger moved its money once."
