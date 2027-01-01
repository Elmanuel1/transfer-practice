#!/usr/bin/env bash
# Runs every app while customers pay at a fixed rate, breaks one thing, and repairs it. Fails when a transfer has a wrong end, when the
# ledger moved other money than it says, or when the apps do not recover by themselves. Needs Linux, Docker and Java 25.
# With the name of a fault it runs that one, and without one it runs all of them. "list" prints their names as JSON.
set -euo pipefail
cd "$(dirname "$0")/.."

FAULTS=(none ledger_killed answers_late ledger_reader_killed kafka_killed kafka_lost kafka_denied debezium_killed redis_killed database_killed
    transfer_service_killed transfer_consumer_killed confirmed_late ledger_frozen network_cut payment_day update
    bank_proxy_killed bank_slow bank_down bank_messages_lost)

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
BROKER=faults-kafka
DEBEZIUM=faults-debezium
CACHE=faults-redis
PROXY=faults-toxiproxy
COLLECTOR_IMAGE=otel/opentelemetry-collector:0.167.0@sha256:5aa3a4501ec3748a48ec7bc1558ce8803d8250f3f859cd8fbc789f3f771dac83
COLLECTOR=faults-collector
METRICS=(--management.otlp.metrics.export.url=http://127.0.0.1:4318/v1/metrics --management.otlp.metrics.export.step=5s)
containers+=("$BROKER" "$DEBEZIUM" "$CACHE" "$PROXY" "$COLLECTOR")
# shellcheck source=debezium/common.sh
source debezium/common.sh
# shellcheck source=load/bank_proxy.sh
source load/bank_proxy.sh
containers+=("$BANK_DEBEZIUM")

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
# PostgreSQL ends the connection of a writer that says nothing for 10 seconds, and only then another instance can be the writer.
[ "$FAULT" != ledger_frozen ] || { FAULT_SECONDS=40 && DURATION=120s; }
# Kafka, an app and two Debezium servers start again before the repair is done, and customers still have to pay after that.
[ "$FAULT" != kafka_lost ] || DURATION=160s
# Six apps start one after the other before the time of the fault begins.
[ "$FAULT" != update ] || DURATION=240s
RATE=${RATE:-$NORMAL_RATE}

# The other instance of an app has the next port that is free.
API_PORT=8081
OTHER_API_PORT=8082
OTHER_LEDGER_PORT=9092
OTHER_READER_PORT=9093
# The apps find each instance of the ledger as in production: a name has an address for each of them.
HOSTS=$OUT/hosts
TRANSFERS_SERVER=127.0.0.1:$PORT
if [ "$FAULT" = network_cut ]; then
    TRANSFERS_SERVER=127.0.0.1:15432
    LEDGER_SERVERS=$TRANSFERS_SERVER
fi

transfers() { sql -d transfers "$@"; }
is_true_of_transfers() { [ "$(transfers -c "$1")" = t ]; }

# The same settings as in production, but it waits for less long before it tries again and before it asks what became of a request.
starts=0
start_app() { # <app>
    local settings=("${METRICS[@]}")
    case $1 in
        transfer-service) settings+=("--server.port=$API_PORT") ;;
        transfer-consumer) settings+=(--retries.topics.copies=1 --retries.topics.min-copies-in-sync=1 "--transfer-consumer.retry-delays=2s,5s"
            --manual-confirm.take-money-limit=5m) ;;
        scheduler) settings+=(--transfers.send-due-every=5s --manual-confirm.every=5s --manual-confirm.after=15s --manual-confirm.take-money-limit=5m
            --bank-payment.every=5s --bank-payment.after=15s) ;;
    esac
    starts=$((starts + 1))
    local log=$OUT/$1-$starts.log
    SPRING_DATASOURCE_URL="jdbc:postgresql://$TRANSFERS_SERVER/transfers" SPRING_DATASOURCE_USERNAME=postgres \
        SPRING_DATA_REDIS_URL=redis://127.0.0.1:56379 SPRING_KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:59092 \
        LEDGER_CLIENT_WRITER_TARGET=dns:///ledger-service:19090 LEDGER_CLIENT_READER_TARGET=dns:///ledger-reader:19091 \
        BANK_CLIENT_PARTNER_TARGET=static://127.0.0.1:9095 BANK_CLIENT_NORTH_TARGET=static://127.0.0.1:1 \
        java -Xmx384m "-Djdk.net.hosts.file=$HOSTS" -jar "$(ls "$JARS/$1/build/libs/$1"-*[0-9].jar)" "${settings[@]}" > "$log" 2>&1 &
    pids[$1]=$!
    until_true grep -q 'Started .*Application in' "$log"
}
kill_app() { # <app, or port of an app of the ledger>
    kill -9 "${pids[$1]}"
    wait "${pids[$1]}" 2> /dev/null || true
}
# It finishes what it does, as in a deployment.
stop_app() { # <app, or port of an app of the ledger>
    kill "${pids[$1]}"
    wait "${pids[$1]}" || true
}

# The payment date comes again and again, for the payments that a customer made in the meantime.
bring_the_payment_day() {
    while true; do
        # It fails while the database is down.
        transfers < load/payment_day.sql 2> /dev/null || true
        sleep 1
    done
}

ledger_has_a_writer() { is_true "SELECT count(*) = 1 FROM pg_locks WHERE locktype = 'advisory' AND granted"; }

# An app waits 200 ms for the ledger. So the ledger moves the money, and the app does not hear of it.
delay_answers() { toxiproxy POST /ledger-service-9090/toxics --json '{"name": "late", "type": "latency", "stream": "downstream", "attributes": {"latency": 300}}'; }
stop_delaying_answers() { toxiproxy DELETE /ledger-service-9090/toxics/late; }
# Nothing arrives, and nobody gets an error. PostgreSQL still runs, and does not know it either.
cut_the_network() {
    for stream in upstream downstream; do
        toxiproxy POST /database/toxics --json "{\"name\": \"$stream\", \"type\": \"timeout\", \"stream\": \"$stream\", \"attributes\": {\"timeout\": 0}}"
    done
}
repair_the_network() { toxiproxy DELETE /database/toxics/upstream && toxiproxy DELETE /database/toxics/downstream; }

# An instance of the ledger is at an address of its own, and the apps find it there as soon as they ask for the name again.
add_instance() { # <app> <address> <port that the apps use> <port of the instance>
    toxiproxy POST '' --json "{\"name\": \"$1-$4\", \"listen\": \"$2:$3\", \"upstream\": \"127.0.0.1:$4\"}"
    echo "$2 $1" >> "$HOSTS"
}

change_the_rights() { docker exec "$BROKER" /opt/kafka/bin/kafka-acls.sh --bootstrap-server 127.0.0.1:59092 --topic '*' --group '*' "$@"; }
# Kafka refuses transfer-consumer to read, as after a mistake with its rights. Debezium only writes, so it goes on.
REFUSE_TO_READ=(--deny-principal User:ANONYMOUS --operation Read)

# The version that this one takes the place of: what the branch below has, which is main without BASE. On main, what it had before.
build_the_version_before() {
    before=$(git merge-base HEAD "${BASE:-origin/main}")
    [ "$before" != "$(git rev-parse HEAD)" ] || before=$(git rev-parse HEAD^1)
    mkdir "$OUT/before"
    git archive "$before" | tar -x -C "$OUT/before"
    local tasks=("${APPS[@]/#/:}" :fictional-bank-proxy)
    (cd "$OUT/before" && ./gradlew --quiet "${tasks[@]/%/:bootJar}")
}
# The new instance of each app runs beside the old one.
start_this_version() {
    for app in "${APPS_OF_TRANSFERS[@]}"; do pids[old-$app]=${pids[$app]}; done
    JARS=.
    start ledger-service "$OTHER_LEDGER_PORT" ledger_service
    start ledger-reader "$OTHER_READER_PORT" ledger_reader
    API_PORT=$OTHER_API_PORT
    for app in "${APPS_OF_TRANSFERS[@]}"; do start_app "$app"; done
}
stop_the_version_before() {
    for app in "${APPS_OF_TRANSFERS[@]}"; do stop_app "old-$app"; done
    stop_app 9091
    stop_app 9090
    # The last one, because it refuses a call that does not name its bank.
    stop_app fictional-bank-proxy
    start_the_proxy
}

# An app saved it there, so the apps use this Redis.
redis_has_a_rate() { [ "$(docker exec "$CACHE" redis-cli -p 56379 EXISTS exchange-rate:USD:EUR)" = 1 ]; }

break_it() {
    case $FAULT in
        none) ;;
        ledger_killed) kill_app 9090 ;;
        answers_late) delay_answers ;;
        ledger_reader_killed) kill_app 9091 ;;
        kafka_killed) docker kill "$BROKER" ;;
        # With its topics, and how far each app has read them.
        kafka_lost) docker rm -fv "$BROKER" ;;
        kafka_denied) change_the_rights --add "${REFUSE_TO_READ[@]}" ;;
        debezium_killed) docker kill "$DEBEZIUM" "$BANK_DEBEZIUM" ;;
        redis_killed) until_true redis_has_a_rate && docker kill "$CACHE" ;;
        database_killed) docker kill "$SERVER" ;;
        transfer_service_killed) kill_app transfer-service ;;
        transfer_consumer_killed) kill_app transfer-consumer ;;
        # Nobody asks again what became of the requests, until it is too late for a new payment.
        confirmed_late) kill_app transfer-consumer && kill_app scheduler && delay_answers && sleep 20 && stop_delaying_answers ;;
        ledger_frozen) kill -STOP "${pids[9090]}" ;;
        network_cut) cut_the_network ;;
        payment_day) kill_app scheduler ;;
        update) start_this_version ;;
        bank_proxy_killed) kill_app fictional-bank-proxy ;;
        bank_slow) slow_the_bank_down ;;
        bank_down) close_the_way_to bank ;;
        bank_messages_lost) close_the_way_to webhook ;;
    esac > /dev/null
}

repair_it() {
    case $FAULT in
        none) ;;
        ledger_killed) start ledger-service 9090 ledger_service ;;
        answers_late) stop_delaying_answers ;;
        ledger_reader_killed) start ledger-reader 9091 ledger_reader ;;
        kafka_killed) docker start "$BROKER" ;;
        # transfer-consumer makes the topics when it starts, and Debezium stops without them.
        kafka_lost) start_kafka && stop_app transfer-consumer && start_app transfer-consumer && start_debezium && start_the_debezium_of_the_bank ;;
        kafka_denied) change_the_rights --remove --force "${REFUSE_TO_READ[@]}" ;;
        debezium_killed) docker start "$DEBEZIUM" "$BANK_DEBEZIUM" ;;
        redis_killed) docker start "$CACHE" ;;
        database_killed) docker start "$SERVER" ;;
        transfer_service_killed) start_app transfer-service ;;
        transfer_consumer_killed) start_app transfer-consumer ;;
        confirmed_late) start_app transfer-consumer && start_app scheduler ;;
        ledger_frozen) kill -CONT "${pids[9090]}" ;;
        network_cut) repair_the_network ;;
        payment_day) start_app scheduler ;;
        update) stop_the_version_before ;;
        bank_proxy_killed) start_the_proxy ;;
        bank_slow) speed_the_bank_up ;;
        bank_down) open_the_way_to bank ;;
        bank_messages_lost) open_the_way_to webhook ;;
    esac > /dev/null
}

# A fault that changes nothing proves nothing.
check_that_it_is_noticed() {
    case $FAULT in
        ledger_killed | answers_late | kafka_killed | kafka_lost | kafka_denied | debezium_killed | transfer_consumer_killed | confirmed_late | bank_proxy_killed | bank_slow | bank_down)
            is_true_of_transfers "SELECT count(*) > 20 FROM transfers WHERE waiting_since < now() - INTERVAL '5 seconds'" || fail 'no request waits' ;;
        redis_killed) grep -q 'The cache is down' "$OUT"/transfer-service-*.log || fail 'no quote needed Redis' ;;
        ledger_frozen) grep -q 'This instance is the writer' "$OUT/ledger-service-$OTHER_LEDGER_PORT.log" || fail 'the other instance is not the writer' ;;
        payment_day) is_true_of_transfers "SELECT count(*) > 20 FROM transfers JOIN quotes ON quotes.id = transfers.quote_id
            WHERE status = 'SCHEDULED' AND waiting_for IS NULL AND payment_date <= (now() AT TIME ZONE 'UTC')::DATE" || fail 'no payment is due' ;;
        update) for log in "$OUT"/transfer-service-*.log; do grep -q 'Created transfer' "$log" || fail "nobody paid with $log"; done ;;
        bank_messages_lost) no_message_arrives || fail 'a message of the bank arrived' ;;
    esac
    # What nobody but the two databases can say.
    wrong=$(transfers < debezium/alert.sql && bank_database < debezium/alert.sql) || [ "$FAULT" = database_killed ] || fail 'the check of Debezium did not run'
    case $FAULT in
        debezium_killed) [ "$wrong" = $'the slot\nthe slot' ] || fail 'nobody hears that Debezium is down' ;;
        none | update) [ -z "$wrong" ] || fail "Debezium does not read, because of $wrong" ;;
    esac
    [ "$FAULT" != kafka_denied ] || grep -q 'TopicAuthorizationException' "$OUT"/transfer-consumer-*.log || fail 'Kafka did not refuse it'
}
# Once it runs again, it must not go on as the writer.
check_the_frozen_one() { [ "$FAULT" != ledger_frozen ] || until_true grep -q 'This instance is not the writer' "$OUT/ledger-service-9090.log"; }
check_who_asked_again() {
    asked_again=$(transfers -c 'SELECT count(*) FROM told WHERE asked_again > 0')
    case $FAULT in
        ledger_reader_killed | database_killed | transfer_service_killed | network_cut) [ "$asked_again" -gt 20 ] || fail "only $asked_again customers had to ask again" ;;
        # An instance that stops can close a connection at the moment when a customer uses it.
        update) [ "$asked_again" -le 20 ] || fail "$asked_again customers had to ask again" ;;
        *) [ "$asked_again" = 0 ] || fail "$asked_again customers had to ask again" ;;
    esac
}

# The alerts of ALERTS.md that have to go off. Others can too, but none without a fault.
check_the_alerts() {
    # The collector still writes, so the last line can be cut off. Without a collector, the apps would write errors.
    perl -ne 'print if /\n\z/' "$OUT/metrics.json" | jq -r -f load/samples.jq | transfers -c 'COPY samples FROM STDIN'
    transfers -v broken="$broken" -v repaired="$repaired" < load/alerts.sql > "$OUT/signals.txt"
    grep -v '^measured: ' "$OUT/signals.txt" > "$OUT/alerts.txt" || true
    grep '^measured: ' "$OUT/signals.txt" > "$OUT/measured.txt"
    { echo && echo "Alerts:" && sed 's/^/- /' "$OUT/alerts.txt" && echo && cat "$OUT/measured.txt"; } | tee -a "$OUT/report.md"
    # The metrics must arrive, or an alert about silence proves nothing.
    local unheard
    unheard=$(transfers -c "SELECT app FROM unnest(string_to_array('${APPS[*]} fictional-bank-proxy', ' ')) AS app WHERE NOT EXISTS (SELECT FROM samples WHERE samples.app = app.app AND at < $broken)")
    [ -z "$unheard" ] || fail "no metrics before the fault from: $unheard"
    local expected=() can_be_silent=''
    case $FAULT in
        none) [ ! -s "$OUT/alerts.txt" ] || fail 'an alert went off while nothing was broken' ;;
        # Its one instance stops before the new one starts. In production nobody hears of that, because the limit is 3 minutes there.
        update)
            can_be_silent='silent: fictional-bank-proxy'
            ! grep -vxF "$can_be_silent" "$OUT/alerts.txt" || fail 'an alert went off while nothing was broken'
            ;;
        ledger_killed) expected=('silent: ledger-service' 'nobody writes' 'the ledger does not answer') ;;
        answers_late | ledger_frozen) expected=('the ledger does not answer') ;;
        ledger_reader_killed) expected=('silent: ledger-reader' 'customers get errors') ;;
        kafka_killed | debezium_killed) expected=('money waits') ;;
        # The repair starts transfer-consumer again.
        kafka_lost) expected=('money waits') can_be_silent='silent: transfer-consumer' ;;
        kafka_denied) expected=('money waits' 'an error in a log') ;;
        redis_killed) expected=('Redis is down') ;;
        database_killed | network_cut) expected=('customers get errors' 'the scheduler cannot read') ;;
        transfer_service_killed) expected=('silent: transfer-service') ;;
        transfer_consumer_killed) expected=('silent: transfer-consumer' 'transfer-consumer does not read' 'money waits') ;;
        confirmed_late) expected=('silent: transfer-consumer' 'silent: scheduler') ;;
        payment_day) expected=('silent: scheduler') ;;
        bank_proxy_killed) expected=('silent: fictional-bank-proxy') ;;
        bank_slow | bank_down) expected=('a bank does not answer') ;;
    esac
    for alert in "${expected[@]}"; do grep -qxF "$alert" "$OUT/alerts.txt" || fail "this alert did not go off: $alert"; done
    ! grep '^silent: ' "$OUT/alerts.txt" | grep -vxF -e "$can_be_silent" "${expected[@]/#/--regexp=}" || fail 'an app that nobody stopped sent no metrics'
}

UNFINISHED="(waiting_for IS NOT NULL OR status IN ('PENDING', 'IN_PROGRESS', 'SCHEDULED') OR (status = 'SETTLED' AND message = 'returned'))"
EVERY_TRANSFER_IS_DONE="SELECT NOT EXISTS (SELECT FROM transfers JOIN quotes ON quotes.id = transfers.quote_id WHERE $UNFINISHED)"
# A quote is made when a customer begins to ask, and is valid for 30 seconds.
everything_from_before_is_done() { is_true_of_transfers "SELECT NOT EXISTS (SELECT FROM transfers JOIN quotes ON quotes.id = transfers.quote_id
    WHERE $UNFINISHED AND expires_at < to_timestamp($1 / 1000.0) + INTERVAL '30 seconds')"; }
# While the first calls are slow, a request can run out of tries. The scheduler then asks what became of it. A line begins with its time.
errors() { # <when the first calls are over, in milliseconds> <log...>
    awk -v warm="$(date -d "@$(($1 / 1000))" +%FT%T)" '/ ERROR / && !($1 < warm && /DeadLetterPublishingRecovererFactory.* won.t be retried/) {
        print FILENAME ": " $0; found = 1 } END { exit !found }' "${@:2}"
}
# What the transfer side and the proxy have saved about them, and every line of a log that names them.
show_unfinished_transfers() {
    local ids
    ids=$(transfers -c "SELECT transfers.id FROM transfers JOIN quotes ON quotes.id = transfers.quote_id WHERE $UNFINISHED ORDER BY waiting_since NULLS FIRST LIMIT 5")
    for id in $ids; do
        echo "==> unfinished transfer $id <=="
        transfers -c "SELECT to_jsonb(transfers) FROM transfers WHERE id = '$id'"
        bank_database -c "SELECT status, reason_code, sends, last_sent_at, next_call, next_call_at, claimed_until FROM payments WHERE id = '$id'"
        bank_database -c "SELECT to_jsonb(cancellation_requests) FROM cancellation_requests WHERE payment_id = '$id'"
        bank_database -c "SELECT to_jsonb(returns) FROM returns WHERE payment_id = '$id'"
        grep -h "$id" "$OUT"/*.log | sort
    done
    # Its log says nothing when it takes calls and answers none.
    jcmd "${pids[fictional-bank]}" Thread.dump_to_file -overwrite "$OUT/bank_threads.txt" && echo '==> threads of the bank <==' && head -n 600 "$OUT/bank_threads.txt"
}
until_recovered() {
    local end=$((SECONDS + RECOVERY_SECONDS))
    until everything_from_before_is_done "$repaired" 2> /dev/null; do
        if [ "$SECONDS" -ge "$end" ]; then
            show_unfinished_transfers || true
            fail "transfers are not done $RECOVERY_SECONDS seconds after the repair"
        fi
        sleep 0.5
    done
    recovered=$(now)
}

wrong_transfers() { transfers -v too_late="$([ "$FAULT" = confirmed_late ] && echo true || echo false)"; }

APPS_OF_TRANSFERS=(exchange-rates transfer-consumer scheduler transfer-service)
APPS=(ledger-service ledger-reader "${APPS_OF_TRANSFERS[@]}")
build "${APPS[@]}" fictional-bank-proxy
if [ "$FAULT" = update ]; then
    build_the_version_before
    JARS=$OUT/before
fi
docker build --quiet -t transfer-migrations -f flyway/Dockerfile flyway/transfers > /dev/null
docker build --quiet -t debezium debezium > /dev/null

start_the_database -c wal_level=logical
sql -c 'CREATE DATABASE transfers'
docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$PORT/transfers" -e FLYWAY_USER=postgres transfer-migrations > /dev/null
transfers < load/faults_setup.sql
make_the_bank_database
if [ "$FAULT" = kafka_denied ]; then
    start_kafka -e KAFKA_AUTHORIZER_CLASS_NAME=org.apache.kafka.metadata.authorizer.StandardAuthorizer -e KAFKA_ALLOW_EVERYONE_IF_NO_ACL_FOUND=true
    # With one rule for a topic, Kafka refuses all that no rule allows.
    change_the_rights --add --allow-principal 'User:*' --operation All > /dev/null
else
    start_kafka
fi
docker run -d --name "$CACHE" --network host --memory 256m "$REDIS" --port 56379 --bind 127.0.0.1 > /dev/null
docker run -d --name "$PROXY" --network host --memory 256m "$TOXIPROXY" -host=127.0.0.1 > /dev/null
toxiproxy POST '' --json "{\"name\": \"database\", \"listen\": \"127.0.0.1:15432\", \"upstream\": \"127.0.0.1:$PORT\"}"
docker run -d --name "$COLLECTOR" --network host --memory 256m --user "$(id -u)" -v "$PWD/load/collector.yaml:/etc/otelcol/config.yaml:ro" -v "$OUT:/out" "$COLLECTOR_IMAGE" > /dev/null
echo "127.0.0.1 localhost $(hostname)" > "$HOSTS"
add_instance ledger-service 127.0.0.2 19090 9090
add_instance ledger-reader 127.0.0.2 19091 9091
start ledger-service 9090 ledger_service
start ledger-reader 9091 ledger_reader
until_true ledger_has_a_writer
case $FAULT in
    ledger_frozen)
        add_instance ledger-service 127.0.0.3 19090 "$OTHER_LEDGER_PORT"
        start ledger-service "$OTHER_LEDGER_PORT" ledger_service ;;
    update)
        add_instance ledger-service 127.0.0.3 19090 "$OTHER_LEDGER_PORT"
        add_instance ledger-reader 127.0.0.3 19091 "$OTHER_READER_PORT" ;;
esac
start_app exchange-rates
until_true is_true_of_transfers 'SELECT count(*) > 0 FROM exchange_rates'
# It makes the topic that Debezium sends to.
start_app transfer-consumer
start_debezium
until_true slot_is_used
start_the_debezium_of_the_bank
start_the_fictional_bank
start_the_proxy
start_app scheduler
start_app transfer-service
if [ "$FAULT" = payment_day ]; then
    bring_the_payment_day &
    pids[payment_day]=$!
fi

docker run --rm --name "$CLIENTS" --network host --memory 3g --user "$(id -u)" -v "$PWD/load:/load:ro" -v "$OUT:/out" \
    -e RATE="$RATE" -e DURATION="$DURATION" -e API_PORTS="$API_PORT $OTHER_API_PORT" -e LATER="$([ "$FAULT" = payment_day ] && echo true)" "$K6" run --quiet --log-format raw --console-output /out/told.tsv /load/customers.js \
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
check_the_frozen_one

wait "$customers" || fail 'k6 failed, or it could not ask at the fixed rate'
until_true is_true_of_transfers "$EVERY_TRANSFER_IS_DONE"
[ "$FAULT" != payment_day ] || kill "${pids[payment_day]}"
check_the_payments_at_the_bank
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
check_the_alerts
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
echo "$FAULT: every transfer has the right end, the ledger moved its money once, and the bank got no payment twice."
