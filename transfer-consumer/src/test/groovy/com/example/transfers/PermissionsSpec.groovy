package com.example.transfers

import com.example.ledger.LedgerApps
import com.example.transfers.config.RequestHandler
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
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
        LedgerApps.useIn(settings)
        PostgresDatabase.useAs('transfer_consumer', settings, [
                'SELECT ON quotes, transfers, users, accounts',
                'UPDATE (status, return_received, reason_code, exchange_rate, received_amount, waiting_for, waiting_since, cancellation) ON transfers',
                // PostgreSQL asks for this to lock a quote. The app never changes one.
                'UPDATE (id) ON quotes'])
    }

    @Autowired
    @Qualifier('waitingTransferHandler')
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
        handler.handle('waits', 'PAY')

        then:
        jdbc.sql("SELECT status FROM transfers WHERE id = 'waits'").query(String).single() == 'COMPLETED'
        BothSides.agree(jdbc, LedgerApps.JDBC)
    }

    def "it cannot #statement"() {
        when:
        jdbc.sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['CREATE TABLE copies (id INT)', 'DROP TABLE transfers', 'DELETE FROM transfers', 'UPDATE quotes SET amount = 1',
                      'UPDATE users SET name = name', 'UPDATE accounts SET bank = bank', 'TABLE exchange_rates',
                      "INSERT INTO transfers (id) VALUES ('new')"]
    }
}
