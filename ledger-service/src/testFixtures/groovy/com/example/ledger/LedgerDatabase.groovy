package com.example.ledger

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient

/** The tables of the ledger, where each app logs in as a user with only the permissions that README.md lists. */
class LedgerDatabase {

    static final String APP = 'ledger_service'
    static final String READER = 'ledger_reader'

    private static final List<String> PERMISSIONS = [
            'SELECT ON accounts, balances, ledger_transactions, ledger_entries, refused_payments',
            'INSERT ON accounts, ledger_transactions, ledger_entries, refused_payments',
            'UPDATE (balance) ON balances',
            'USAGE ON SEQUENCE outside_account_number']
    private static final String READER_PERMISSION = 'SELECT ON accounts, balances, ledger_transactions, ledger_entries'

    static {
        def server = JdbcClient.create(PostgresServer.dataSource())
        [APP, READER].each { server.sql("CREATE ROLE $it LOGIN".toString()).update() }
        createTables('postgres')
    }

    static void createTables(String database) {
        def dataSource = PostgresServer.dataSource(database)
        Flyway.configure().dataSource(dataSource).locations('classpath:db/ledger').load().migrate()
        def owner = JdbcClient.create(dataSource)
        PERMISSIONS.each { owner.sql("GRANT $it TO $APP".toString()).update() }
        owner.sql("GRANT $READER_PERMISSION TO $READER".toString()).update()
    }

    static String url(String database = 'postgres', int port = PostgresServer.port) {
        PostgresServer.url(APP, database, port)
    }

    static String readerUrl() {
        PostgresServer.url(READER)
    }

    /** Each transaction has two sides that add up to zero, each balance is what its entries say, and no payment uses money of another. */
    static void booksAreRight(JdbcClient jdbc) {
        assert jdbc.sql('''
                SELECT t.id FROM ledger_transactions t
                LEFT JOIN ledger_entries e ON e.ledger_transaction_id = t.id
                GROUP BY t.id
                HAVING count(e.id) <> 2
                    OR count(e.id) FILTER (WHERE e.currency = t.currency AND (e.account_id, e.amount)
                                           IN ((t.from_account_id, -t.amount), (t.to_account_id, t.amount))) <> 2''')
                .query(Long).list() == []
        assert jdbc.sql('''
                SELECT b.account_id FROM balances b
                LEFT JOIN ledger_entries e ON e.account_id = b.account_id AND e.currency = b.currency
                GROUP BY b.account_id, b.currency
                HAVING b.balance <> b.starting_balance + COALESCE(SUM(e.amount), 0)''')
                .query(String).list() == []
        assert jdbc.sql('''
                SELECT t.client_id FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                WHERE e.account_id = 'in_transit' OR e.account_id LIKE 'bank_clearing%'
                GROUP BY t.product, t.client_id, e.account_id, e.currency HAVING SUM(e.amount) < 0''')
                .query(String).list() == []
    }
}
