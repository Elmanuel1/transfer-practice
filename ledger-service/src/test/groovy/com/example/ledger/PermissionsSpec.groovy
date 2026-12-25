package com.example.ledger

import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource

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
}
