package com.example.ledgerreader

import com.example.ledger.LedgerDatabase
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import spock.lang.Specification

// The user of the reader can only read. The other tests show that its permissions are enough.
class PermissionsSpec extends Specification {

    def "it cannot #statement"() {
        when:
        JdbcClient.create(new DriverManagerDataSource(LedgerDatabase.readerUrl())).sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['accounts', 'balances', 'ledger_transactions', 'ledger_entries'].collectMany {
            ["INSERT INTO $it DEFAULT VALUES", "DELETE FROM $it", "TRUNCATE $it", "DROP TABLE $it", "SELECT 1 FROM $it FOR UPDATE"]*.toString()
        } + ['UPDATE balances SET balance = 1',
             "UPDATE accounts SET name = 'Bob'",
             'CREATE TABLE copies (id INT)',
             "SELECT nextval('outside_account_number')",
             'TABLE refused_payments',
             'TABLE flyway_schema_history']
    }
}
