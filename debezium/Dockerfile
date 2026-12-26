# Tells Kafka which transfers wait. The address and the user of the database come from DATABASE_HOST, DATABASE_USER and
# DATABASE_PASSWORD, and the address of Kafka from KAFKA_BOOTSTRAP_SERVERS.
FROM quay.io/debezium/server:3.8.0.Final@sha256:dccd877fbbb006ccbfb62f1c5bb16a9062757408beb56c537a27f69109a62274

USER root

# The official image reads many databases and sends to many systems. These parts are for others than PostgreSQL and Kafka, and
# have known vulnerabilities.
RUN rm -r connectors \
    && rm lib/commons-beanutils-*.jar lib/fastjson-*.jar lib/guava-*.jar lib/jackson-core-3.*.jar lib/jackson-databind-3.*.jar \
          lib/microsoft-kiota-abstractions-*.jar lib/okhttp-*.jar lib/rocketmq-logback-classic-*.jar

USER jboss

COPY application.properties /debezium/config/
