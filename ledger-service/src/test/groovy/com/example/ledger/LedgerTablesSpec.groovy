package com.example.ledger

import com.example.ledger.models.ledger.LedgerAccount
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import org.springframework.dao.DataIntegrityViolationException

// What the tables refuse, whatever the code above them does.
class LedgerTablesSpec extends LedgerSpecification {

    def "every account of our own that the ledger can use is in the table, and the other way round"() {
        given:
        def ourOwn = Currency.values().collectMany { currency ->
            [new LedgerAccount.InTransit(currency), new LedgerAccount.Exchange(currency), new LedgerAccount.FeeIncome(currency)] +
                    Bank.values().collect { new LedgerAccount.BankClearing(it, currency) }
        }

        expect:
        jdbc.sql("SELECT id FROM accounts WHERE kind <> 'CUSTOMER'").query(String).set() == ourOwn*.id() as Set
        ourOwn.every { LedgerAccount.of(it.id(), it.currency()) == it }
        LedgerAccount.of('acc_1', Currency.USD) == new LedgerAccount.Customer('acc_1')
    }

    def "each account of our own has the currency that its name ends with"() {
        expect:
        jdbc.sql("SELECT id FROM accounts WHERE kind <> 'CUSTOMER' AND id NOT LIKE '%' || currency").query(String).list() == []
    }

    def "#kind with the currency #currency is not an account"() {
        when:
        jdbc.sql('INSERT INTO accounts (id, kind, currency) VALUES (?, ?, ?)').params('wrong', kind, currency).update()

        then:
        thrown(DataIntegrityViolationException)

        where:
        kind         | currency
        'CUSTOMER'   | 'USD'
        'FEE_INCOME' | null
    }

    def "a transaction cannot have a parent of another transfer"() {
        given:
        insert('other:HOLD', 'other', 'HOLD', null)

        when:
        insert("$transfer:POST", transfer, 'POST', 'other:HOLD')

        then:
        thrown(DataIntegrityViolationException)
    }

    def "an account of our own cannot store a balance"() {
        when:
        jdbc.sql("INSERT INTO balances (account_id, currency, starting_balance, posted_balance) VALUES ('fee_income_USD', 'USD', 0, 0)").update()

        then:
        thrown(DataIntegrityViolationException)
    }

    def "more than the posted money cannot be held"() {
        given:
        def account = newAccount(USD: 10)

        when:
        jdbc.sql('UPDATE balances SET held_amount = 11 WHERE account_id = ?').param(account).update()

        then:
        thrown(DataIntegrityViolationException)
    }

    private void insert(String id, String transferId, String kind, String parent) {
        jdbc.sql('INSERT INTO ledger_transactions (id, transfer_id, kind, parent_ledger_transaction_id) VALUES (?, ?, ?, ?)')
                .params(id, transferId, kind, parent).update()
    }
}
