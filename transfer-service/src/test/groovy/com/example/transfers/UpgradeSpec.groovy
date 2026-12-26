package com.example.transfers

import org.flywaydb.core.Flyway
import org.springframework.beans.factory.annotation.Autowired

import javax.sql.DataSource

// The migrations on tables that already have customers and transfers, in a schema of their own.
class UpgradeSpec extends ApiSpecification {

    @Autowired
    DataSource dataSource

    def cleanup() {
        flyway('latest').clean()
    }

    def "customers, receivers and ledger entries move to their new places"() {
        given:
        flyway('11').migrate()
        [
                '''INSERT INTO "upgrade".accounts (id, bank, holder_name, holder_street, holder_postcode, holder_town, holder_country)
                   VALUES ('a', 'NORTH', 'Alice', '1 Street', '10001', 'New York', 'US'),
                          ('b', 'PARTNER', 'Alice', '2 Street', '10002', 'New York', 'US')''',
                '''INSERT INTO "upgrade".quotes (id, idempotency_key, account_id, amount, currency, counterparty,
                       counterparty_account_number, counterparty_bank, received_currency, payment_date, bank, fee,
                       exchange_rate, received_amount, expires_at)
                   VALUES ('out', 'k1', 'a', 10, 'USD', 'Ada', 'DE1', 'DEUTDEFF', 'USD', CURRENT_DATE, 'NORTH', 0, 1, 10, CURRENT_TIMESTAMP),
                          ('in', 'k2', 'a', 5, 'USD', 'b', NULL, NULL, 'USD', CURRENT_DATE, NULL, 0, 1, 5, CURRENT_TIMESTAMP)''',
                '''INSERT INTO "upgrade".transfers (id, quote_id, status, return_received, exchange_rate, received_amount)
                   VALUES ('out', 'out', 'PENDING', FALSE, 1, 10), ('in', 'in', 'SCHEDULED', FALSE, 1, 5)''',
                '''INSERT INTO "upgrade".ledger_transactions (id, transfer_id, kind)
                   VALUES ('out:HOLD', 'out', 'HOLD'), ('in:HOLD', 'in', 'HOLD')''',
                '''INSERT INTO "upgrade".ledger_entries (ledger_transaction_id, account_id, amount, currency)
                   VALUES ('out:HOLD', 'a', -10, 'USD'), ('out:HOLD', 'bank_clearing_USD', 10, 'USD'),
                          ('in:HOLD', 'a', -5, 'USD'), ('in:HOLD', 'bank_clearing_USD', 5, 'USD')'''
        ].each { jdbc.sql(it).update() }

        when:
        flyway('latest').migrate()

        then:
        rows('SELECT a.id, u.street FROM "upgrade".accounts a JOIN "upgrade".users u ON u.id = a.user_id ORDER BY a.id') ==
                [['a', '1 Street'], ['b', '2 Street']]
        rows('SELECT id, receiver_account_id, receiver_name, receiver_account_number, omitted_fields FROM "upgrade".quotes ORDER BY id') ==
                [['in', 'b', null, null, ''], ['out', null, 'Ada', 'DE1', '']]
        rows('SELECT id, waiting_for, waiting_since, required_route FROM "upgrade".transfers ORDER BY id') ==
                [['in', null, null, null], ['out', null, null, 'BANK']]
        rows('SELECT account_id FROM "upgrade".ledger_entries ORDER BY id') ==
                [['a'], ['bank_clearing_NORTH_USD'], ['a'], ['in_transit_USD']]
    }

    private List<List<Object>> rows(String sql) {
        jdbc.sql(sql).query().listOfRows().collect { it.values().toList() }
    }

    private Flyway flyway(String target) {
        Flyway.configure().dataSource(dataSource).schemas('upgrade').defaultSchema('upgrade').target(target).cleanDisabled(false).load()
    }
}
