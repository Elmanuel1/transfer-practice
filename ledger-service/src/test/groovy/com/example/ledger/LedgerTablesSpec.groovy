package com.example.ledger

import com.example.ledger.models.ledger.LedgerAccount
import com.example.transfers.models.bank.Bank
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException

// What the tables refuse, whatever the code above them does.
class LedgerTablesSpec extends LedgerSpecification {

    def "every account of our own that the ledger can use is in the table, and the other way round"() {
        given:
        def ourOwn = [new LedgerAccount.InTransit(), new LedgerAccount.Exchange(), new LedgerAccount.FeeIncome()] +
                Bank.values().collect { new LedgerAccount.BankClearing(it) }

        expect:
        jdbc.sql("SELECT id FROM accounts WHERE kind = 'OUR_OWN'").query(String).set() == ourOwn*.id() as Set
        ourOwn.every { LedgerAccount.of(it.id()) == it }
        LedgerAccount.of('acc_1') == new LedgerAccount.Customer('acc_1')
    }

    def "an account of the kind #kind cannot have the details #name, #bank and #number"() {
        when:
        jdbc.sql('INSERT INTO accounts (id, kind, name, bank, account_number) VALUES (?, ?, ?, ?, ?)')
                .params(id, kind, name, bank, number).update()

        then:
        thrown(DataIntegrityViolationException)

        where:
        id                | kind       | name    | bank   | number
        'acc_wrong'       | 'CUSTOMER' | 'Alice' | 'Bank' | '1'
        'outside_1'       | 'OUTSIDE'  | 'Bob'   | null   | '1'
        'bank_clearing_X' | 'OUR_OWN'  | 'Us'    | null   | null
        'acc_wrong'       | 'OTHER'    | null    | null   | null
    }

    def "a #kind account cannot have the id #id"() {
        when:
        jdbc.sql('INSERT INTO accounts (id, kind) VALUES (?, ?)').params(id, kind).update()

        then:
        def refused = thrown(DataIntegrityViolationException)
        refused.message.contains('id_fits_the_kind')

        where:
        id                | kind
        'bank_clearing_1' | 'CUSTOMER'
        'outside_1'       | 'CUSTOMER'
        'acc_1'           | 'OUR_OWN'
        'acc_1'           | 'OUTSIDE'
    }

    def "an account of our own cannot store a balance"() {
        when:
        jdbc.sql("INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('fee_income', 'USD', 0, 0)").update()

        then:
        thrown(DataIntegrityViolationException)
    }

    def "a customer cannot have less than nothing"() {
        given:
        def account = newAccount(USD: 10)

        when:
        jdbc.sql('UPDATE balances SET balance = -0.01 WHERE account_id = ?').param(account).update()

        then:
        thrown(DataIntegrityViolationException)
    }

    def "money that does not wait has no paying bank"() {
        given:
        def (alice, bob) = [newAccount(USD: 0), newAccount(USD: 0)]

        when:
        jdbc.sql("""
                INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency, paying_bank)
                VALUES ('TEST', ?, ?, ?, 40, 'USD', 'USD', 'PARTNER')""").params(transfer, alice, bob).update()

        then:
        thrown(DataIntegrityViolationException)
    }

    def "one payment cannot take money #what"() {
        given:
        def (alice, bob) = [newAccount(USD: 0), newAccount(USD: 0)]

        when:
        jdbc.sql("""
                INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency)
                VALUES ('TEST', :id, :alice, 'in_transit', 40, 'USD', 'USD'), ('TEST', :id, :from, :to, 40, :currency, :currency)""")
                .param('id', transfer).param('alice', alice).param('from', second == 'alice' ? alice : bob)
                .param('to', to == 'bob' ? bob : to).param('currency', currency).update()

        then:
        thrown(DuplicateKeyException)

        where:
        what                              | second  | to           | currency
        'twice'                           | 'alice' | 'in_transit' | 'USD'
        'again in another currency'       | 'alice' | 'in_transit' | 'EUR'
        'to wait and to pay at once'      | 'alice' | 'bob'        | 'USD'
        'to wait and to pay in euros'     | 'alice' | 'exchange'   | 'EUR'
        'from two senders'                | 'bob'   | 'in_transit' | 'USD'
    }
}
