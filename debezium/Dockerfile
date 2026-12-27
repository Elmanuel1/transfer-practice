# Tells Kafka which transfers wait. The address and the user of the database come from DATABASE_HOST, DATABASE_USER and
# DATABASE_PASSWORD, and the address of Kafka from KAFKA_BOOTSTRAP_SERVERS.
#
# Not the newest release: Debezium builds the image of that one again every night and deletes the one before, so its digest is gone
# after a day. An image whose tag was not changed for weeks stays.
FROM quay.io/debezium/server:3.7.0.Final@sha256:f66869737e4dad136f75c5a5ada2211491e9c8296af98a3d56b79a6d56c386d7

USER root

# The official image reads many databases and sends to many systems. These parts are for others than PostgreSQL and Kafka, and
# have known vulnerabilities. Not every release has all of them. The security scan fails when a vulnerable one is left.
RUN rm -rf connectors \
    && rm -f lib/commons-beanutils-*.jar lib/fastjson-*.jar lib/guava-*.jar lib/jackson-core-3.*.jar lib/jackson-databind-3.*.jar \
          lib/microsoft-kiota-abstractions-*.jar lib/okhttp-*.jar lib/rocketmq-logback-classic-*.jar

USER jboss

COPY application.properties /debezium/config/
