package com.example.transfers

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

import javax.sql.DataSource

// The permissions that README.md lists for this app are enough, and allow nothing else.
@DirtiesContext
class PermissionsSpec extends ApiSpecification {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        PostgresDatabase.useAs('transfer_service', settings, [
                'SELECT ON users, accounts, balances, quotes, transfers, bank_events, ledger_transactions, ledger_entries, exchange_rates',
                'INSERT ON quotes, transfers, bank_events, ledger_transactions, ledger_entries',
                'UPDATE (posted_balance, held_amount) ON balances',
                'UPDATE (status, return_received, reason_code, exchange_rate, received_amount, waiting_for, waiting_since) ON transfers',
                // PostgreSQL asks for this to lock a quote. The app never changes one.
                'UPDATE (id) ON quotes'])
    }

    @Autowired
    DataSource dataSource

    @Override
    JdbcClient testDataJdbc() {
        PostgresDatabase.OWNER
    }

    def "it moves money inside, to another currency, and through a bank and back"() {
        when:
        def inside = moveMoney('acc_1', 'acc_2', 10)
        def exchanged = moveMoney('acc_1', 'acc_4', 10)
        def outside = pendingTransfer('acc_1', 100)

        then:
        [inside, exchanged]*.status == [201, 201]
        bankEvent(outside, 'SETTLED').status == 200
        bankEvent(outside, 'RETURNED', 'back', 'AC04').status == 200
        get("/transfers/$outside").body.status == 'RETURNED'
        get('/accounts/acc_1/ledger').status == 200
        balances('acc_1', 'USD') == [978.8, 978.8]
    }

    def "it cannot #statement"() {
        when:
        JdbcClient.create(dataSource).sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << [
                'CREATE TABLE copies (id INT)',
                'ALTER TABLE balances ADD COLUMN note TEXT',
                'DROP TABLE balances',
                'TRUNCATE ledger_entries',
                'DELETE FROM transfers',
                'UPDATE ledger_entries SET amount = 0',
                'UPDATE balances SET starting_balance = 0',
                'UPDATE quotes SET amount = 1',
                "INSERT INTO balances (account_id, currency, starting_balance, posted_balance) VALUES ('acc_2', 'EUR', 1, 1)",
                "INSERT INTO exchange_rates (from_currency, to_currency, rate, published_at, fetched_at) VALUES ('USD', 'EUR', 9, now(), now())",
                "SELECT pg_read_file('PG_VERSION')"]
    }
}
