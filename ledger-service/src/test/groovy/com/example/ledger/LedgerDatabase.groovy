package com.example.ledger

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient

/** The tables of the ledger, where the app logs in as a user with only the permissions that README.md lists. */
class LedgerDatabase {

    static final String APP = 'ledger_service'

    private static final List<String> PERMISSIONS = [
            'SELECT ON accounts, balances, ledger_transactions, ledger_entries, refused_payments',
            'INSERT ON accounts, ledger_transactions, ledger_entries, refused_payments',
            'UPDATE (balance) ON balances',
            'USAGE ON SEQUENCE outside_account_number']

    static {
        JdbcClient.create(PostgresServer.dataSource()).sql("CREATE ROLE $APP LOGIN".toString()).update()
        createTables('postgres')
    }

    static void createTables(String database) {
        def dataSource = PostgresServer.dataSource(database)
        Flyway.configure().dataSource(dataSource).locations('classpath:db/ledger').load().migrate()
        def owner = JdbcClient.create(dataSource)
        PERMISSIONS.each { owner.sql("GRANT $it TO $APP".toString()).update() }
    }

    static String url(String database = 'postgres', int port = PostgresServer.port) {
        PostgresServer.url(APP, database, port)
    }
}
