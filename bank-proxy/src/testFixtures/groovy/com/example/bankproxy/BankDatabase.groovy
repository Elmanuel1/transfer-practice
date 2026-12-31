package com.example.bankproxy

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient

import javax.sql.DataSource

/** The database of one bank, where the app logs in as a user with only the permissions that README.md lists. */
class BankDatabase {

    static final String NAME = 'bank'
    static final String APP = 'bank_proxy'
    /** The amount and the people of a payment never change. */
    private static final String CHANGED =
            'status, reason_code, cancelled_by, sends, first_sent_at, last_sent_at, next_call, next_call_at, claimed_until, returned_at'

    static {
        def server = JdbcClient.create(PostgresServer.dataSource())
        server.sql("CREATE ROLE $APP LOGIN".toString()).update()
        server.sql("CREATE DATABASE $NAME".toString()).update()
        Flyway.configure().dataSource(PostgresServer.dataSource(NAME)).locations('classpath:db/bank').load().migrate()
        def bank = JdbcClient.create(PostgresServer.dataSource(NAME))
        bank.sql("GRANT SELECT, INSERT, UPDATE ($CHANGED) ON payments TO $APP".toString()).update()
        bank.sql("GRANT SELECT, INSERT, UPDATE, DELETE ON cancellation_requests TO $APP".toString()).update()
        bank.sql("GRANT SELECT, INSERT, UPDATE (confirmed_at) ON returns TO $APP".toString()).update()
        bank.sql("GRANT SELECT, INSERT, UPDATE (processed_at, try_again_at) ON bank_messages TO $APP".toString()).update()
    }

    /** Logs in as a superuser, and not as the app. */
    static DataSource dataSource() {
        PostgresServer.dataSource(NAME)
    }

    static String url(int port = PostgresServer.port) {
        PostgresServer.url(APP, NAME, port)
    }
}
