-- An administrator of PostgreSQL runs this once in the database of the ledger, before the first migration. It can be run
-- again. It sets no passwords: the administrator does that. They protect these users only where pg_hba.conf asks for a
-- password. With the method trust, anyone who reaches the server can log in as any user.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'ledger_migrations') THEN
        CREATE ROLE ledger_migrations LOGIN;
    END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'ledger_service') THEN
        CREATE ROLE ledger_service LOGIN;
    END IF;
    EXECUTE format('REVOKE ALL ON DATABASE %I FROM PUBLIC', current_database());
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO ledger_migrations, ledger_service', current_database());
END
$$;

REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO ledger_migrations;
GRANT USAGE ON SCHEMA public TO ledger_service;
