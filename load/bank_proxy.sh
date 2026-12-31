# The proxy of PARTNER with its database, its Debezium and the fictional bank, for the fault test. faults.sh sources it.
# shellcheck shell=bash

# Where the bank and the proxy listen. Between them is a toxiproxy with the two other ports, so the test can break either way.
BANK_PORT=9097
WEBHOOK_PORT=9096
TO_THE_BANK=19097
TO_THE_WEBHOOK=19096
BANK_DEBEZIUM=faults-bank-debezium

bank_database() { sql -d bank "$@"; }
is_true_of_the_bank() { [ "$(bank_database -c "$1")" = t ]; }

# It writes what it takes and pays to its log. See FictionalBankApp.
start_the_fictional_bank() {
    BANK_KEY=$(openssl rand -hex 16)
    BANK_WEBHOOK_KEY=$(openssl rand -hex 16)
    ./gradlew --quiet :fictional-bank-proxy:bank
    BANK_KEY=$BANK_KEY BANK_WEBHOOK_KEY=$BANK_WEBHOOK_KEY java -Xmx128m -cp 'fictional-bank-proxy/build/bank/*' com.example.fictionalbank.FictionalBankApp \
        "$BANK_PORT" "$TO_THE_WEBHOOK" > "$OUT/bank.log" 2> "$OUT/bank_errors.log" &
    pids[fictional-bank]=$!
    until_true bash -c "echo > /dev/tcp/127.0.0.1/$BANK_PORT"
    toxiproxy POST '' --json "{\"name\": \"bank\", \"listen\": \"127.0.0.1:$TO_THE_BANK\", \"upstream\": \"127.0.0.1:$BANK_PORT\"}"
    toxiproxy POST '' --json "{\"name\": \"webhook\", \"listen\": \"127.0.0.1:$TO_THE_WEBHOOK\", \"upstream\": \"127.0.0.1:$WEBHOOK_PORT\"}"
}
# Nobody can connect to it.
close_the_way_to() { toxiproxy POST "/$1" --json '{"enabled": false}'; } # <bank or webhook>
open_the_way_to() { toxiproxy POST "/$1" --json '{"enabled": true}'; }
# The proxy waits 2 seconds. So the bank takes the payment, and the proxy does not hear of it.
slow_the_bank_down() { toxiproxy POST /bank/toxics --json '{"name": "slow", "type": "latency", "stream": "downstream", "attributes": {"latency": 3000}}'; }
speed_the_bank_up() { toxiproxy DELETE /bank/toxics/slow; }
no_message_arrives() { is_true_of_the_bank "SELECT max(received_at) < now() - INTERVAL '10 seconds' FROM bank_messages"; }

# The same settings as in production, but it asks the bank sooner after a call without an answer.
# The version before calls not-found-counts-after not-found-trusted-after, and each version ignores the name that it does not know.
proxy_starts=0
start_the_proxy() {
    proxy_starts=$((proxy_starts + 1))
    local log=$OUT/fictional-bank-proxy-$proxy_starts.log
    BANK_NAME=PARTNER BANK_URL=http://127.0.0.1:$TO_THE_BANK BANK_KEY=$BANK_KEY BANK_WEBHOOK_KEY=$BANK_WEBHOOK_KEY \
        SPRING_DATASOURCE_URL="jdbc:postgresql://$TRANSFERS_SERVER/bank" SPRING_DATASOURCE_USERNAME=postgres \
        java -Xmx384m -jar "$(ls "$JARS"/fictional-bank-proxy/build/libs/fictional-bank-proxy-*[0-9].jar)" "${METRICS[@]}" \
        --bank-proxy.connect-timeout=1s --bank-proxy.answer-timeout=2s --bank-proxy.send-valid-for=1s --bank-proxy.claim-for=5s \
        --bank-proxy.not-found-counts-after=10s --bank-proxy.not-found-trusted-after=10s --bank-proxy.status-every=5s --bank-proxy.cancellation-status-every=2s \
        --bank-proxy.cancellation-status-for=4s > "$log" 2>&1 &
    pids[fictional-bank-proxy]=$!
    until_true grep -q 'Started .*Application in' "$log"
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

every_payment_has_a_result() { is_true_of_the_bank "SELECT count(*) > 50 AND bool_and(status IN ('PAID', 'NOT_PAID', 'FAILED', 'CANCELLED')) FROM payments"; }
bank_has_none_twice() { [ -z "$(grep '^TAKEN' "$OUT/bank.log" | sort | uniq -d)" ]; }
# No money of a payment that the bank made went back, and no customer paid for one that it did not make.
bank_paid_what_the_customers_paid() {
    diff -q <(sed -n 's/^PAID //p' "$OUT/bank.log" | sort) <(transfers -c "SELECT transfers.id FROM transfers JOIN quotes ON quotes.id = quote_id
        WHERE quotes.bank IS NOT NULL AND status IN ('SETTLED', 'RETURNED')" | sort)
}
# Kafka waits 3 seconds before it gives a new reader its partitions, so the reader has to wait longer than that.
every_result_is_in_kafka() {
    docker exec "$BROKER" /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:59092 --topic partner.public.payments \
        --from-beginning --timeout-ms 10000 2> /dev/null | jq -r 'select(.status == "PAID" or .status == "NOT_PAID" or .status == "FAILED" or .status == "CANCELLED").id' \
        | sort -u > "$OUT/results_in_kafka.txt"
    diff -q <(bank_database -c 'SELECT id FROM payments' | sort) "$OUT/results_in_kafka.txt"
}

# The last message can still be on its way.
check_the_payments_at_the_bank() {
    until_true every_payment_has_a_result
    bank_has_none_twice || fail 'the bank got a payment twice'
    until_true bank_paid_what_the_customers_paid
    # A Kafka that was lost does not have the results from before.
    [ "$FAULT" = kafka_lost ] || until_true every_result_is_in_kafka
    is_true_of_transfers "SELECT count(*) > 20 FROM transfers WHERE status = 'CANCELLED'" || fail 'too few customers cancelled in time'
}
