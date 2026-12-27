package com.example.transfers

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient
import spock.lang.Specification

import javax.sql.DataSource

// The migrations on tables that already have customers and transfers, in a database of their own.
class UpgradeSpec extends Specification {

    static final JdbcClient SERVER = JdbcClient.create(PostgresServer.dataSource())

    DataSource dataSource = PostgresServer.dataSource('upgrade')
    JdbcClient jdbc = JdbcClient.create(dataSource)

    def setup() {
        SERVER.sql('CREATE DATABASE upgrade').update()
    }

    def cleanup() {
        SERVER.sql('DROP DATABASE upgrade').update()
    }

    def "customers, receivers and ledger entries move to their new places"() {
        given:
        flyway('11').migrate()
        [
                '''INSERT INTO accounts (id, bank, holder_name, holder_street, holder_postcode, holder_town, holder_country)
                   VALUES ('a', 'NORTH', 'Alice', '1 Street', '10001', 'New York', 'US'),
                          ('b', 'PARTNER', 'Alice', '2 Street', '10002', 'New York', 'US')''',
                '''INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, counterparty,
                       counterparty_account_number, counterparty_bank, received_currency, payment_date, bank, fee,
                       exchange_rate, received_amount, expires_at)
                   VALUES ('out', 'k1', 'a', 10, 'USD', 'Ada', 'DE1', 'DEUTDEFF', 'USD', CURRENT_DATE, 'NORTH', 0, 1, 10, CURRENT_TIMESTAMP),
                          ('in', 'k2', 'a', 5, 'USD', 'b', NULL, NULL, 'USD', CURRENT_DATE, NULL, 0, 1, 5, CURRENT_TIMESTAMP)''',
                '''INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount)
                   VALUES ('out', 'out', 'PENDING', FALSE, 1, 10), ('in', 'in', 'SCHEDULED', FALSE, 1, 5)''',
                '''INSERT INTO ledger_transactions (id, transfer_id, kind)
                   VALUES ('out:HOLD', 'out', 'HOLD'), ('in:HOLD', 'in', 'HOLD')''',
                '''INSERT INTO ledger_entries (ledger_transaction_id, account_id, amount, currency)
                   VALUES ('out:HOLD', 'a', -10, 'USD'), ('out:HOLD', 'bank_clearing_USD', 10, 'USD'),
                          ('in:HOLD', 'a', -5, 'USD'), ('in:HOLD', 'bank_clearing_USD', 5, 'USD')'''
        ].each { jdbc.sql(it).update() }

        when:
        flyway('21').migrate()

        then:
        rows('SELECT a.id, u.street FROM accounts a JOIN users u ON u.id = a.user_id ORDER BY a.id') ==
                [['a', '1 Street'], ['b', '2 Street']]
        rows('SELECT id, receiver_account_id, receiver_name, receiver_account_number, omitted_fields FROM quotes ORDER BY id') ==
                [['in', 'b', null, null, ''], ['out', null, 'Ada', 'DE1', '']]
        rows('SELECT id, waiting_for, waiting_since, required_route FROM transfers ORDER BY id') ==
                [['in', null, null, null], ['out', null, null, 'BANK']]
        rows('SELECT account_id FROM ledger_entries ORDER BY id') ==
                [['a'], ['bank_clearing_NORTH_USD'], ['a'], ['in_transit_USD']]

        when: "the ledger has a database of its own"
        flyway('latest').migrate()

        then: "its old tables are gone, and the transfers and the accounts are still there"
        rows("SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename").flatten() ==
                ['accounts', 'bank_events', 'exchange_rates', 'flyway_schema_history', 'quotes', 'transfers', 'users']
        rows('SELECT id, status, required_route FROM transfers ORDER BY id') == [['in', 'SCHEDULED', null], ['out', 'PENDING', 'BANK']]
        rows('SELECT id FROM accounts WHERE user_id IS NOT NULL ORDER BY id') == [['a'], ['b']]
    }

    private List<List<Object>> rows(String sql) {
        jdbc.sql(sql).query().listOfRows().collect { it.values().toList() }
    }

    private Flyway flyway(String target) {
        Flyway.configure().dataSource(dataSource).target(target).load()
    }
}
