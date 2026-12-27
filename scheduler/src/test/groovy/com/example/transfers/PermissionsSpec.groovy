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

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

// The permissions that README.md lists for this app are enough, and allow nothing else.
@DirtiesContext
// The ledger is down here, and the app does its other work all the same.
@SpringBootTest(properties = ['transfers.send-due-every=100ms', 'ledger.client.writer-target=static://127.0.0.1:1', 'ledger.client.reader-target=static://127.0.0.1:1'])
class PermissionsSpec extends Specification {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        PostgresDatabase.useAs('scheduler', settings, [
                'SELECT ON quotes, transfers, exchange_rates',
                'UPDATE (status, return_received, reason_code, exchange_rate, received_amount, waiting_for, waiting_since) ON transfers',
                // PostgreSQL asks for this to lock a quote. The app never changes one.
                'UPDATE (id) ON quotes'])
    }

    @Autowired
    JdbcClient jdbc

    @Autowired
    MeterRegistry registry

    def "on the payment date, a bank gets a transfer, and one inside waits for its money to move"() {
        given: "10 USD that someone gets in EUR, at the rate of the day, held until today"
        PostgresDatabase.OWNER.sql('''
                INSERT INTO exchange_rates (from_currency, to_currency, rate, published_at, fetched_at)
                VALUES ('USD', 'EUR', 0.92, now(), now());
                INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_account_id, receiver_name, bank,
                    received_currency, payment_date, max_rate_change_percent, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                VALUES ('inside', 'inside', 'acc_1', 10, 'USD', 'acc_4', NULL, NULL, 'EUR', CURRENT_DATE - 1, 5, '', 0, 0.9, 9, now()),
                       ('bank', 'bank', 'acc_1', 10, 'USD', NULL, 'Ada', 'PARTNER', 'EUR', CURRENT_DATE - 1, 5, '', 0, 0.9, 9, now());
                INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount)
                VALUES ('inside', 'inside', 'SCHEDULED', FALSE, 0.9, 9), ('bank', 'bank', 'SCHEDULED', FALSE, 0.9, 9)''').update()

        expect:
        new PollingConditions(timeout: 20).eventually {
            assert state('inside') == [status: 'SCHEDULED', waiting_for: 'DELIVER', received_amount: 9.2]
            assert state('bank') == [status: 'IN_PROGRESS', waiting_for: null, received_amount: 9.2]
        }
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
        ['SEND', 'RETURN'].every { oldestAge(it) in 0..1 }
    }

    def "it reports how late the oldest scheduled transfer is, and how long the oldest payment has been at its bank"() {
        given: "one that was due 31 days ago and has no rate, and one that a bank has had for 30 days. Three older ones do not count"
        PostgresDatabase.OWNER.sql("""
                INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_name, bank, received_currency,
                    payment_date, max_rate_change_percent, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                VALUES ('late', 'late', 'acc_1', 10, 'USD', 'Ada', 'PARTNER', 'JPY', CURRENT_DATE - 31, 5, '', 0, 150, 1500, now() - INTERVAL '40 days'),
                       ('silent', 'silent', 'acc_1', 10, 'USD', 'Ada', 'PARTNER', 'USD', CURRENT_DATE - 31, NULL, '', 0, 1, 10, now() - INTERVAL '30 days');
                INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_name, bank, received_currency,
                    payment_date, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                SELECT id, id, 'acc_1', 10, 'USD', 'Ada', 'PARTNER', 'USD', CURRENT_DATE - 50, '', 0, 1, 10, now() - INTERVAL '50 days'
                FROM (VALUES ('stopped'), ('failed'), ('paid')) AS other (id);
                INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount)
                VALUES ('late', 'late', 'SCHEDULED', FALSE, 150, 1500), ('silent', 'silent', 'IN_PROGRESS', FALSE, 1, 10),
                       ('paid', 'paid', 'SETTLED', FALSE, 1, 10);
                INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount, waiting_for, waiting_since)
                VALUES ('stopped', 'stopped', 'SCHEDULED', FALSE, 1, 10, 'RETURN', now()), ('failed', 'failed', 'IN_PROGRESS', FALSE, 1, 10, 'RETURN', now())""").update()
        def sinceMidnight = Duration.between(Instant.now().truncatedTo(ChronoUnit.DAYS), Instant.now())

        expect:
        def due = Duration.ofDays(31) + sinceMidnight
        age('transfers.oldest.age', 'state', 'due') in due.toSeconds()..due.toSeconds() + 30
        // The clock of the database can be a little ahead.
        def atBank = Duration.ofDays(30)
        age('transfers.oldest.age', 'state', 'at_bank') in atBank.toSeconds() - 5..atBank.toSeconds() + 30

        when: "it is one that the version before IN_PROGRESS saved"
        PostgresDatabase.OWNER.sql("UPDATE transfers SET status = 'PENDING' WHERE id = 'silent'").update()

        then:
        age('transfers.oldest.age', 'state', 'at_bank') in atBank.toSeconds() - 5..atBank.toSeconds() + 30
    }

    private Map<String, Object> state(String id) {
        jdbc.sql('SELECT status, waiting_for, received_amount FROM transfers WHERE id = ?').param(id).query().singleRow()
    }

    private int oldestAge(String request) {
        age('transfer.requests.oldest.age', 'request', request)
    }

    private int age(String name, String tag, String value) {
        registry.get(name).tag(tag, value).timeGauge().value(TimeUnit.SECONDS) as int
    }

    def "it cannot #statement"() {
        when:
        jdbc.sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['CREATE TABLE copies (id INT)', 'DROP TABLE transfers', 'DELETE FROM transfers',
                      'UPDATE quotes SET amount = 1', 'TABLE users']
    }
}
