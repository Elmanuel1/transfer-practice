package com.example.bankproxy

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient

import javax.sql.DataSource

/** The database of one bank, where the app logs in as a user with only the permissions that README.md lists. */
class BankDatabase {

    static final String NAME = 'bank'
    static final String APP = 'bank_proxy'

    static {
        def server = JdbcClient.create(PostgresServer.dataSource())
        server.sql("CREATE ROLE $APP LOGIN".toString()).update()
        server.sql("CREATE DATABASE $NAME".toString()).update()
        Flyway.configure().dataSource(PostgresServer.dataSource(NAME)).locations('classpath:db/bank').load().migrate()
        JdbcClient.create(PostgresServer.dataSource(NAME)).sql("GRANT SELECT, INSERT ON payments TO $APP".toString()).update()
    }

    /** Logs in as a superuser, and not as the app. */
    static DataSource dataSource() {
        PostgresServer.dataSource(NAME)
    }

    static String url(int port = PostgresServer.port) {
        PostgresServer.url(APP, NAME, port)
    }
}
