# Creates and changes the tables of the transfer database, and exits. It is deployed separately from the apps.
# The address and the user come from FLYWAY_URL, FLYWAY_USER and FLYWAY_PASSWORD.
FROM flyway/flyway:13.12.2-alpine@sha256:f5b9740a05ef38fc31356dcf2e7796dafc693ea289546e82c7699d37f83349af

# The official image has the drivers of some twenty databases, and Linux packages from the day it was published.
RUN apk upgrade --no-cache \
    && find /flyway/drivers -mindepth 1 -maxdepth 1 ! -name 'postgresql-*.jar' -exec rm -r {} +

COPY *.sql /flyway/sql/

# PostgreSQL stores a computed column. Only the H2 of the tests has no word for it.
ENV FLYWAY_PLACEHOLDERS_STORED=STORED
USER 65534

CMD ["migrate"]
