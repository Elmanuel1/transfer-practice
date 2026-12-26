package com.example.transfers

import com.example.transfers.config.RequestHandler
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification

// The permissions that README.md lists for this app are enough, and allow nothing else.
@DirtiesContext
@SpringBootTest(properties = ['spring.kafka.admin.auto-create=false', 'spring.kafka.listener.auto-startup=false'])
class PermissionsSpec extends Specification {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        PostgresDatabase.useAs('transfer_consumer', settings, [
                'SELECT ON balances, quotes, transfers',
                'INSERT ON ledger_transactions, ledger_entries',
                'UPDATE (posted_balance, held_amount) ON balances',
                'UPDATE (status, return_received, reason_code, exchange_rate, received_amount, waiting_for, waiting_since) ON transfers',
                // PostgreSQL asks for this to lock a quote. The app never changes one.
                'UPDATE (id) ON quotes'])
    }

    @Autowired
    RequestHandler handler

    @Autowired
    JdbcClient jdbc

    def "it carries out a payment that waits"() {
        given:
        PostgresDatabase.OWNER.sql('''
                INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_account_id, received_currency,
                    payment_date, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                VALUES ('waits', 'waits', 'acc_1', 10, 'USD', 'acc_2', 'USD', CURRENT_DATE, '', 0, 1, 10, now());
                INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount, waiting_for, waiting_since)
                VALUES ('waits', 'waits', 'PENDING', FALSE, 1, 10, 'PAY', now() - INTERVAL '1 minute')''').update()

        when:
        handler.handle('waits')

        then:
        jdbc.sql("SELECT status FROM transfers WHERE id = 'waits'").query(String).single() == 'COMPLETED'
        jdbc.sql("SELECT posted_balance FROM balances WHERE account_id = 'acc_2' AND currency = 'USD'").query(BigDecimal).single() == 60
    }

    def "it cannot #statement"() {
        when:
        jdbc.sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['CREATE TABLE copies (id INT)', 'DROP TABLE transfers', 'DELETE FROM transfers', 'UPDATE quotes SET amount = 1',
                      'UPDATE ledger_entries SET amount = 0', 'TABLE users', 'TABLE exchange_rates',
                      "INSERT INTO transfers (id) VALUES ('new')"]
    }
}
