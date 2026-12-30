# Kafka and Debezium, for the tests that need them. A test sources it from the root of the repository. It names the containers in BROKER and
# DEBEZIUM, the port of PostgreSQL in PORT, or in DATABASE_PORT when Debezium has to use another one, and has the functions of load/wait.sh and is_true.
# SLOT is the name of the slot, and TOPIC_PREFIX the first word of each topic. The others that Debezium gets are in DEBEZIUM_SETTINGS.
# shellcheck shell=bash

TOXIPROXY=ghcr.io/shopify/toxiproxy:2.13.0@sha256:5d3dae09bc185dcc5ff6cf43abf6062a4a720aff0c4306a471e773acdcd107aa
SLOT=waiting_transfers
TOPIC_PREFIX=transfers
DEBEZIUM_SETTINGS=()
# From here on, Debezium reads the database of the proxy of PARTNER.
read_a_bank() {
    SLOT=payment_status
    TOPIC_PREFIX=partner
    DEBEZIUM_SETTINGS=(-e DATABASE_NAME=bank -e PUBLICATION=payment_status -e TABLE=public.payments
        -e "COLUMNS=public.payments.id,public.payments.status" -e SLOT="$SLOT" -e TOPIC_PREFIX="$TOPIC_PREFIX")
}

KAFKA=apache/kafka:4.4.0@sha256:833b867a9585a141da455dc2b57431c65cbccb27f11c91f694444cca9f777e0f

# A topic can be there although the answer came too late, and it is asked for again.
make_topic() { docker exec "$BROKER" /opt/kafka/bin/kafka-topics.sh --bootstrap-server 127.0.0.1:59092 --create --if-not-exists --topic "$1" --partitions 1 > /dev/null; }
start_kafka() { # [option of docker run...]
    docker run -d --name "$BROKER" --network host --memory 1g -e KAFKA_HEAP_OPTS=-Xmx512m -e KAFKA_NODE_ID=1 -e KAFKA_PROCESS_ROLES=broker,controller \
        -e KAFKA_LISTENERS=PLAINTEXT://127.0.0.1:59092,CONTROLLER://127.0.0.1:59093 -e KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:59092 \
        -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT \
        -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@127.0.0.1:59093 -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 \
        -e KAFKA_AUTO_CREATE_TOPICS_ENABLE=false "$@" "$KAFKA" > /dev/null
    until_true make_topic "__debezium-heartbeat.$TOPIC_PREFIX"
}

start_debezium() { # [setting=value of its own...]
    docker rm -f "$DEBEZIUM" > /dev/null 2>&1 || true
    docker run -d --name "$DEBEZIUM" --network host --memory 1g -e DATABASE_HOST=127.0.0.1 -e DATABASE_PORT="${DATABASE_PORT:-$PORT}" \
        -e DATABASE_USER=debezium -e DATABASE_PASSWORD=not-asked-for -e DATABASE_SSLMODE=disable "${DEBEZIUM_SETTINGS[@]}" \
        -e KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:59092 -e JAVA_OPTS="-Xmx512m ${*/#/-D}" debezium > /dev/null
}
toxiproxy() { curl --silent --show-error --fail --retry 30 --retry-all-errors --retry-delay 1 -X "$1" "http://127.0.0.1:8474/proxies$2" "${@:3}" > /dev/null; }
slot_is_used() { is_true "SELECT active AND confirmed_flush_lsn IS NOT NULL FROM pg_replication_slots WHERE slot_name = '$SLOT'"; }
