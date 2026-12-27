# The proxy of PARTNER with its database, its Debezium and the fictional bank, for the fault test. faults.sh sources it.
# No app calls the proxy yet, so the test saves payments in its database.
# shellcheck shell=bash

BANK_PORT=9097
BANK_DEBEZIUM=faults-bank-debezium

bank_database() { sql -d bank "$@"; }
is_true_of_the_bank() { [ "$(bank_database -c "$1")" = t ]; }

# The bank writes the id of each payment that it takes to its log.
start_the_fictional_bank() {
    BANK_KEY=$(openssl rand -hex 16)
    ./gradlew --quiet :fictional-bank-proxy:bank
    BANK_KEY=$BANK_KEY java -Xmx128m -cp 'fictional-bank-proxy/build/bank/*' com.example.fictionalbank.FictionalBank "$BANK_PORT" > "$OUT/bank.log" 2>&1 &
    pids[fictional-bank]=$!
    until_true bash -c "echo > /dev/tcp/127.0.0.1/$BANK_PORT"
}

# The same settings as in production, but it asks the bank sooner after a call without an answer.
start_the_proxy() {
    BANK_URL=http://127.0.0.1:$BANK_PORT BANK_KEY=$BANK_KEY BANK_WEBHOOK_KEY=$(openssl rand -hex 16) \
        SPRING_DATASOURCE_URL="jdbc:postgresql://$TRANSFERS_SERVER/bank" SPRING_DATASOURCE_USERNAME=postgres \
        java -Xmx384m -jar "$(ls fictional-bank-proxy/build/libs/fictional-bank-proxy-*[0-9].jar)" --management.otlp.metrics.export.enabled=false \
        --bank-proxy.connect-timeout=1s --bank-proxy.answer-timeout=2s --bank-proxy.send-valid-for=1s --bank-proxy.claim-for=5s \
        --bank-proxy.not-found-trusted-after=10s --bank-proxy.status-every=5s > "$OUT/fictional-bank-proxy-1.log" 2>&1 &
    pids[fictional-bank-proxy]=$!
    until_true grep -q 'Started .*Application in' "$OUT/fictional-bank-proxy-1.log"
}

make_the_bank_database() {
    docker build --quiet -t bank-migrations -f flyway/Dockerfile flyway/bank > /dev/null
    sql -c 'CREATE DATABASE bank'
    docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$PORT/bank" -e FLYWAY_USER=postgres bank-migrations > /dev/null
    bank_database -c 'GRANT SELECT (id, status) ON payments TO debezium'
}

# In a shell of its own, because the names in debezium/common.sh are those of the transfers.
start_the_debezium_of_the_bank() (
    DEBEZIUM=$BANK_DEBEZIUM
    read_a_bank
    # Both run on this machine, and each has a port.
    DEBEZIUM_SETTINGS+=(-e QUARKUS_HTTP_PORT=8088)
    make_topic "__debezium-heartbeat.$TOPIC_PREFIX"
    make_topic "$TOPIC_PREFIX.public.payments"
    start_debezium
    until_true slot_is_used
)

save_a_payment_for_the_bank() { bank_database -v id="bank_$1" < debezium/save_bank.sql > /dev/null 2>&1; }

every_result_is_in_kafka() {
    docker exec "$BROKER" /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:59092 --topic partner.public.payments \
        --partition 0 --offset earliest --timeout-ms 3000 2> /dev/null | jq -r 'select(.status == "PAID").id' | sort -u > "$OUT/paid_in_kafka.txt"
    diff -q "$OUT/paid.txt" "$OUT/paid_in_kafka.txt"
}
bank_has_them_once() { diff -q "$OUT/paid.txt" <(sort "$OUT/bank.log"); }
# The last payment can be saved just after the test stopped saving them, so the list is made again each time.
bank_and_kafka_have_them() {
    is_true_of_the_bank "SELECT count(*) > 50 AND bool_and(status = 'PAID') FROM payments" || return 1
    bank_database -c 'SELECT id FROM payments' | sort > "$OUT/paid.txt"
    bank_has_them_once && every_result_is_in_kafka
}

check_the_payments_at_the_bank() { until_true bank_and_kafka_have_them; }
