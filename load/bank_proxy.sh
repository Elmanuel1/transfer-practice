# The proxy of PARTNER with its database, its Debezium and the fictional bank, for the fault test. faults.sh sources it.
# shellcheck shell=bash

BANK_PORT=9097
# Where the proxy takes the messages of the bank.
WEBHOOK_PORT=9096
BANK_DEBEZIUM=faults-bank-debezium

bank_database() { sql -d bank "$@"; }
is_true_of_the_bank() { [ "$(bank_database -c "$1")" = t ]; }

# The bank writes the id of each payment that it takes to its log. The message of a payment says what it does with it.
start_the_fictional_bank() {
    BANK_KEY=$(openssl rand -hex 16)
    BANK_WEBHOOK_KEY=$(openssl rand -hex 16)
    ./gradlew --quiet :fictional-bank-proxy:bank
    BANK_KEY=$BANK_KEY BANK_WEBHOOK_KEY=$BANK_WEBHOOK_KEY java -Xmx128m -cp 'fictional-bank-proxy/build/bank/*' com.example.fictionalbank.FictionalBank "$BANK_PORT" "$WEBHOOK_PORT" > "$OUT/bank.log" 2>&1 &
    pids[fictional-bank]=$!
    until_true bash -c "echo > /dev/tcp/127.0.0.1/$BANK_PORT"
}

# The same settings as in production, but it asks the bank sooner after a call without an answer.
start_the_proxy() {
    BANK_URL=http://127.0.0.1:$BANK_PORT BANK_KEY=$BANK_KEY BANK_WEBHOOK_KEY=$BANK_WEBHOOK_KEY \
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

every_payment_has_a_result() { is_true_of_the_bank "SELECT count(*) > 50 AND bool_and(status IN ('PAID', 'NOT_PAID')) FROM payments"; }
bank_has_them_once() { diff -q "$OUT/payments.txt" <(sort "$OUT/bank.log"); }
# No money of a payment that is at the bank went back for another reason than the answer of the bank.
transfers_have_their_results() {
    diff -q "$OUT/payments.txt" <(transfers -c "SELECT transfers.id FROM transfers JOIN quotes ON quotes.id = quote_id
        WHERE quotes.bank IS NOT NULL AND (status IN ('SETTLED', 'RETURNED') OR reason_code = 'AC01')" | sort)
}
# Kafka waits 3 seconds before it gives a new reader its partitions, so the reader has to wait longer than that.
every_result_is_in_kafka() {
    docker exec "$BROKER" /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:59092 --topic partner.public.payments \
        --from-beginning --timeout-ms 10000 2> /dev/null | jq -r 'select(.status == "PAID" or .status == "NOT_PAID").id' \
        | sort -u > "$OUT/results_in_kafka.txt"
    diff -q "$OUT/payments.txt" "$OUT/results_in_kafka.txt"
}

# The last message can still be on its way.
check_the_payments_at_the_bank() {
    until_true every_payment_has_a_result
    bank_database -c 'SELECT id FROM payments' | sort > "$OUT/payments.txt"
    until_true bank_has_them_once
    until_true transfers_have_their_results
    until_true every_result_is_in_kafka
}
