# Creates and changes the tables of one database, and exits. It is deployed separately from the apps. Each folder here has
# the SQL files of one database, and makes an image of its own.
# The address and the user come from FLYWAY_URL, FLYWAY_USER and FLYWAY_PASSWORD.
FROM flyway/flyway:13.12.2-alpine@sha256:f5b9740a05ef38fc31356dcf2e7796dafc693ea289546e82c7699d37f83349af

# The official image serves some twenty databases. This one needs PostgreSQL only. Flyway loads each plugin when it
# starts, and a plugin without its driver stops it, so both go.
RUN apk upgrade --no-cache \
    && find /flyway/drivers -mindepth 1 -maxdepth 1 ! -name 'postgresql-*.jar' -exec rm -r {} + \
    && find /flyway/lib/flyway -name 'flyway-database-*.jar' ! -name 'flyway-database-postgresql-*.jar' -delete \
    && rm /flyway/lib/flyway/flyway-firebird-*.jar /flyway/lib/flyway/flyway-gcp-*.jar \
          /flyway/lib/flyway/flyway-locations-s3-*.jar /flyway/lib/flyway/flyway-mysql-*.jar \
          /flyway/lib/flyway/flyway-singlestore-*.jar /flyway/lib/flyway/flyway-sqlserver-*.jar

COPY *.sql /flyway/sql/

# For the transfer database: PostgreSQL stores a computed column. Only the H2 of the tests has no word for it.
ENV FLYWAY_PLACEHOLDERS_STORED=STORED
USER 65534

CMD ["migrate"]
