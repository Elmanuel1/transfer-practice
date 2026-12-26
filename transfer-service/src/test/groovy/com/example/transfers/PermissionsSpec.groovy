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
                'SELECT ON users, accounts, quotes, transfers, bank_events, exchange_rates',
                'INSERT ON quotes, transfers, bank_events',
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
        given:
        def account = newAccount(1000)

        when:
        def inside = moveMoney(account, newAccount(0), 10)
        def exchanged = moveMoney(account, newAccount(0, 'EUR'), 10)
        def outside = pendingTransfer(account, 100)

        then:
        [inside, exchanged]*.status == [201, 201]
        bankEvent(outside, 'SETTLED').status == 200
        bankEvent(outside, 'RETURNED', 'back', 'AC04').status == 200
        get("/transfers/$outside").body.status == 'RETURNED'
        get("/accounts/$account/ledger").status == 200
        balances(account) == [978.8, 978.8]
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
                'ALTER TABLE transfers ADD COLUMN note TEXT',
                'DROP TABLE transfers',
                'TRUNCATE quotes',
                'DELETE FROM transfers',
                'TABLE balances',
                'TABLE ledger_transactions',
                'TABLE ledger_entries',
                'UPDATE quotes SET amount = 1',
                "INSERT INTO exchange_rates (from_currency, to_currency, rate, published_at, fetched_at) VALUES ('USD', 'EUR', 9, now(), now())",
                "SELECT pg_read_file('PG_VERSION')"]
    }
}
