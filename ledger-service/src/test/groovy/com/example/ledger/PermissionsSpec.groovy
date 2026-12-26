package com.example.ledger

import com.example.transfers.database.PostgresServer
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource

import java.sql.DriverManager
import java.sql.SQLException

// The permissions that README.md lists for this app allow nothing else. The other tests show that they are enough,
// because the app has only these in all of them.
class PermissionsSpec extends LedgerSpecification {

    def "it cannot #statement"() {
        when:
        JdbcClient.create(new DriverManagerDataSource(LedgerDatabase.url())).sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << [
                'CREATE TABLE copies (id INT)',
                'ALTER TABLE balances DROP COLUMN balance',
                'ALTER TABLE balances DISABLE TRIGGER USER',
                'DROP TABLE balances',
                'TRUNCATE ledger_entries',
                'UPDATE balances SET starting_balance = 1',
                "UPDATE balances SET account_id = 'acc_2'",
                "INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('acc_1', 'EUR', 1, 1)",
                'DELETE FROM balances',
                "UPDATE accounts SET name = 'Bob'",
                'DELETE FROM accounts',
                'UPDATE ledger_transactions SET amount = 1',
                'DELETE FROM ledger_transactions',
                'UPDATE ledger_entries SET amount = 1',
                'DELETE FROM ledger_entries',
                'UPDATE refused_payments SET reason = reason',
                'DELETE FROM refused_payments',
                'TABLE flyway_schema_history',
                "SELECT pg_read_file('PG_VERSION')"]
    }

    def "the reader cannot take the lock of the writer, or any other"() {
        given:
        def reader = JdbcClient.create(new DriverManagerDataSource(LedgerDatabase.readerUrl()))

        when:
        reader.sql('SELECT pg_try_advisory_lock(7001)').query().singleRow()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'
        reader.sql("""SELECT count(*) AS functions, count(*) FILTER (WHERE has_function_privilege(oid, 'EXECUTE')) AS allowed
                      FROM pg_proc WHERE proname LIKE '%advisory%'""").query().singleRow().with { it.functions > 20 && it.allowed == 0 }
    }

    def "no user connects to the database of the other side, or takes a connection of another"() {
        given:
        def server = JdbcClient.create(new DriverManagerDataSource(PostgresServer.url()))
        def others = ['transfer_service', 'transfer_consumer', 'scheduler', 'exchange_rates', 'transfer_migrations', 'debezium']
        others.each { server.sql("CREATE ROLE $it LOGIN".toString()).update() }
        server.sql('CREATE DATABASE transfers').update()
        ['ALTER ROLE', 'REVOKE CONNECT'].each { server.sql(LedgerDatabase.readme(it)).update() }
        def ledgers = [LedgerDatabase.APP, LedgerDatabase.READER, LedgerDatabase.MIGRATIONS]

        expect:
        ledgers.every { stateOfLogin(it, 'transfers') == '42501' && stateOfLogin(it, 'ledger') == null }
        others.every { stateOfLogin(it, 'ledger') == '42501' && stateOfLogin(it, 'transfers') == null }

        and: "all limits together fit into what PostgreSQL has by default"
        def limits = server.sql('SELECT rolconnlimit FROM pg_roles WHERE rolname IN (:users)').param('users', ledgers + others).query(Integer).list()
        limits.size() == 9 && limits.every { it > 0 }
        limits.sum() < server.sql("""SELECT sum(CASE name WHEN 'max_connections' THEN boot_val::int ELSE -boot_val::int END)
                                     FROM pg_settings WHERE name IN ('max_connections', 'superuser_reserved_connections')""").query(Integer).single()

        when: "Flyway creates the tables with its limit, and the reader takes all its connections"
        server.sql('CREATE DATABASE limited').update()
        LedgerDatabase.createTables('limited')
        def open = (1..50).collect { DriverManager.getConnection(LedgerDatabase.readerUrl()) }

        then:
        stateOfLogin(LedgerDatabase.READER, 'ledger') == '53300'
        stateOfLogin(LedgerDatabase.APP, 'ledger') == null

        cleanup:
        open*.close()
        ledgers.each { server.sql("ALTER ROLE $it CONNECTION LIMIT -1".toString()).update() }
    }

    /** The error of PostgreSQL, or null when the user gets a connection. */
    private static String stateOfLogin(String user, String database) {
        try {
            DriverManager.getConnection(PostgresServer.url(user, database)).close()
            return null
        } catch (SQLException refused) {
            return refused.SQLState
        }
    }
}
