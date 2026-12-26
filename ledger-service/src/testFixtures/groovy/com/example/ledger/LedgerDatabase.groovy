package com.example.ledger

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient

import javax.sql.DataSource

/** The tables of the ledger, where each app logs in as a user with only the permissions that README.md lists. */
class LedgerDatabase {

    /** A database of its own, because the one of the transfers has tables with the same names. */
    static final String NAME = 'ledger'
    static final String APP = 'ledger_service'
    static final String READER = 'ledger_reader'

    private static final List<String> PERMISSIONS = [
            'SELECT ON accounts, balances, ledger_transactions, ledger_entries, refused_payments',
            'INSERT ON accounts, ledger_transactions, ledger_entries, refused_payments',
            'UPDATE (balance) ON balances',
            'USAGE ON SEQUENCE outside_account_number']
    private static final String READER_PERMISSION = 'SELECT ON accounts, balances, ledger_transactions, ledger_entries'

    private static final String WRONG_BOOKS = LedgerDatabase.getResource('/wrong_books.sql').text

    static {
        def server = JdbcClient.create(PostgresServer.dataSource())
        [APP, READER].each { server.sql("CREATE ROLE $it LOGIN".toString()).update() }
        server.sql("CREATE DATABASE $NAME".toString()).update()
        createTables(NAME)
    }

    static void createTables(String database) {
        def dataSource = PostgresServer.dataSource(database)
        Flyway.configure().dataSource(dataSource).locations('classpath:db/ledger').load().migrate()
        def owner = JdbcClient.create(dataSource)
        PERMISSIONS.each { owner.sql("GRANT $it TO $APP".toString()).update() }
        owner.sql("GRANT $READER_PERMISSION TO $READER".toString()).update()
    }

    /** Logs in as the owner of the tables, and not as an app. */
    static DataSource dataSource() {
        PostgresServer.dataSource(NAME)
    }

    static String url(String database = NAME, int port = PostgresServer.port) {
        PostgresServer.url(APP, database, port)
    }

    static String readerUrl() {
        PostgresServer.url(READER, NAME)
    }

    /** Each transaction has two sides that add up to zero, each balance is what its entries say, and no payment uses money of another. */
    static void booksAreRight(JdbcClient jdbc) {
        assert jdbc.sql(WRONG_BOOKS).query().listOfRows() == []
    }
}
