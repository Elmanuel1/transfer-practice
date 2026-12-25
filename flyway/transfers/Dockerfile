# Creates and changes the tables of the transfer database, and exits. It runs once per deployment, before the apps start.
# The address and the user come from FLYWAY_URL, FLYWAY_USER and FLYWAY_PASSWORD.
FROM flyway/flyway:12.11.0@sha256:d24a5083a9d423bbbd5b8faa49819b6211740efef9c9d4c9d5d6307788952936

COPY *.sql /flyway/sql/

# PostgreSQL stores a computed column. Only the H2 of the tests has no word for it.
ENV FLYWAY_PLACEHOLDERS_STORED=STORED
USER 65534

CMD ["migrate"]
