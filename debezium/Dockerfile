# Tells Kafka which transfers wait. The address and the user of the database come from DATABASE_HOST, DATABASE_USER and
# DATABASE_PASSWORD, and the address of Kafka from KAFKA_BOOTSTRAP_SERVERS.
FROM quay.io/debezium/server:3.8.0.Final@sha256:dccd877fbbb006ccbfb62f1c5bb16a9062757408beb56c537a27f69109a62274

COPY application.properties /debezium/config/
