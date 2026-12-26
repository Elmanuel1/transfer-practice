package com.example.transfers

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.TimeUnit

// The permissions that README.md lists for this app are enough, and allow nothing else.
@DirtiesContext
@SpringBootTest(properties = 'transfers.send-due-every=100ms')
class PermissionsSpec extends Specification {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        PostgresDatabase.useAs('scheduler', settings, [
                'SELECT ON balances, quotes, transfers, exchange_rates',
                'INSERT ON ledger_transactions, ledger_entries',
                'UPDATE (posted_balance, held_amount) ON balances',
                'UPDATE (status, return_received, reason_code, exchange_rate, received_amount, waiting_for, waiting_since) ON transfers',
                // PostgreSQL asks for this to lock a quote. The app never changes one.
                'UPDATE (id) ON quotes'])
    }

    @Autowired
    JdbcClient jdbc

    @Autowired
    MeterRegistry registry

    def "it sends a transfer whose payment date has come"() {
        given: "10 USD that a customer gets in EUR, at the rate of the day, held until today"
        // One statement string is one transaction, so the app sees the transfer only with its hold.
        PostgresDatabase.OWNER.sql('''
                INSERT INTO exchange_rates (from_currency, to_currency, rate, published_at, fetched_at)
                VALUES ('USD', 'EUR', 0.92, now(), now());
                INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_account_id, received_currency,
                    payment_date, max_rate_change_percent, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                VALUES ('due', 'due', 'acc_1', 10, 'USD', 'acc_4', 'EUR', CURRENT_DATE - 1, 5, '', 0, 0.9, 9, now());
                INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount)
                VALUES ('due', 'due', 'SCHEDULED', FALSE, 0.9, 9);
                INSERT INTO ledger_transactions (id, transfer_id, kind) VALUES ('due:HOLD', 'due', 'HOLD');
                INSERT INTO ledger_entries (ledger_transaction_id, account_id, amount, currency)
                VALUES ('due:HOLD', 'acc_1', -10, 'USD'), ('due:HOLD', 'in_transit_USD', 10, 'USD');
                UPDATE balances SET held_amount = 10 WHERE account_id = 'acc_1' AND currency = 'USD'''').update()

        expect:
        new PollingConditions(timeout: 20).eventually {
            assert jdbc.sql("SELECT status FROM transfers WHERE id = 'due'").query(String).single() == 'COMPLETED'
        }
        jdbc.sql("SELECT posted_balance FROM balances WHERE account_id = 'acc_4' AND currency = 'EUR'").query(BigDecimal).single() == 209.2
    }

    def "it reports how long the oldest request waits, and 0 when none does"() {
        given: "two that wait for the ledger, for 5 and 2 minutes"
        [5, 2].each {
            PostgresDatabase.OWNER.sql("""
                    INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_account_id, received_currency,
                        payment_date, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                    VALUES ('waits$it', 'waits$it', 'acc_1', 10, 'USD', 'acc_2', 'USD', CURRENT_DATE, '', 0, 1, 10, now());
                    INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount, waiting_for, waiting_since)
                    VALUES ('waits$it', 'waits$it', 'PENDING', FALSE, 1, 10, 'PAY', now() - INTERVAL '$it minutes')""".toString()).update()
        }

        expect:
        oldestAge('PAY') in 300..330
        ['SEND', 'DELIVER', 'RETURN'].every { oldestAge(it) in 0..1 }
    }

    private int oldestAge(String request) {
        registry.get('transfer.requests.oldest.age').tag('request', request).timeGauge().value(TimeUnit.SECONDS) as int
    }

    def "it cannot #statement"() {
        when:
        jdbc.sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['CREATE TABLE copies (id INT)', 'DROP TABLE transfers', 'DELETE FROM transfers',
                      'UPDATE quotes SET amount = 1', 'UPDATE ledger_entries SET amount = 0', 'TABLE users']
    }
}
