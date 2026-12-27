# Tells Kafka which transfers wait. The address and the user of the database come from DATABASE_HOST, DATABASE_USER and
# DATABASE_PASSWORD, and the address of Kafka from KAFKA_BOOTSTRAP_SERVERS.

# Not from the official image: for the newest release that one is built again every night and the one before is deleted, so its digest
# is gone after a day. This is the archive that it is made of.
FROM alpine:3.24@sha256:f59abe656b692d901e184be3445e084786602108599d2a51d229c0f5a48c71bf AS alpine

FROM alpine AS archive

ADD --checksum=sha256:7a282fdfb9883c3ac55139fd060ed504bf614d9f46cd4e230857468a864af6a6 \
    https://repo1.maven.org/maven2/io/debezium/debezium-server-dist/3.8.0.Final/debezium-server-dist-3.8.0.Final.tar.gz /tmp/debezium.tar.gz

# It reads many databases and sends to many systems. These parts are for others than PostgreSQL and Kafka, and have known
# vulnerabilities.
RUN mkdir /debezium \
    && tar xzf /tmp/debezium.tar.gz -C /debezium --strip-components 1 \
    && cd /debezium \
    && rm -r connectors \
    && rm lib/commons-beanutils-*.jar lib/fastjson-*.jar lib/guava-*.jar lib/jackson-core-3.*.jar lib/jackson-databind-3.*.jar \
          lib/microsoft-kiota-abstractions-*.jar lib/okhttp-*.jar lib/rocketmq-logback-classic-*.jar

FROM alpine

# run.sh needs bash. Java is a package of Alpine, so the security scan sees its version, and a new build takes the newest one.
RUN apk upgrade --no-cache && apk add --no-cache bash openjdk21-jre-headless

COPY --from=archive /debezium /debezium
COPY application.properties /debezium/config/

USER 65534
WORKDIR /debezium
CMD ["/debezium/run.sh"]
