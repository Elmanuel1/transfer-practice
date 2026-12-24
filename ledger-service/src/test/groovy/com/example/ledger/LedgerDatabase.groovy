package com.example.ledger

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway

import java.time.Duration

/** The PostgreSQL of the tests, with the users and tables of production. The app logs in as its own user. */
class LedgerDatabase {

    static final String APP = 'ledger_service'

    static EmbeddedPostgres start() {
        def postgres = EmbeddedPostgres.builder().setPGStartupWait(Duration.ofSeconds(60)).start()
        createTables(postgres, 'postgres')
        postgres
    }

    static void createTables(EmbeddedPostgres postgres, String database) {
        postgres.getDatabase('postgres', database).connection.withCloseable {
            it.createStatement().execute(new File('ledger-migrations/setup.sql').text)
        }
        Flyway.configure()
                .dataSource(postgres.getDatabase('ledger_migrations', database))
                .locations('filesystem:ledger-migrations/src/main/resources/db/ledger')
                .load().migrate()
    }
}
