package com.example.transfers

import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import org.springframework.dao.DataIntegrityViolationException

// What the tables refuse, whatever the code above them does.
class DatabaseRulesSpec extends ApiSpecification {

    def "every bank and currency has the accounts that a transfer needs"() {
        expect:
        jdbc.sql("SELECT id FROM accounts WHERE kind <> 'CUSTOMER'").query(String).set() ==
                Currency.values().collectMany { currency ->
                    ["fee_income_$currency", "exchange_$currency", "in_transit_$currency"] +
                            Bank.values().collect { "bank_clearing_${it}_$currency" }
                }*.toString() as Set
    }

    def "a settlement belongs to the hold of its own transfer"() {
        given:
        def account = newAccount(1000)
        def (one, other) = [pendingTransfer(account, 10), pendingTransfer(account, 10)]

        when:
        addToLedger("$one:POST", one, 'POST', "$other:HOLD")

        then:
        thrown(DataIntegrityViolationException)
    }

    def "a settlement resolves a hold and nothing else"() {
        given:
        def transfer = pendingTransfer(newAccount(1000), 10)
        bankEvent(transfer, 'SETTLED')

        when:
        addToLedger("$transfer:CANCEL", transfer, 'CANCEL', "$transfer:POST")

        then:
        thrown(DataIntegrityViolationException)
    }

    def "a transfer that is #status cannot take the other route"() {
        given:
        def from = newAccount(1000)
        def transfer = (inside ? moveMoney(from, newAccount(0), 10) : sendOut(from, 10)).body.id

        when:
        jdbc.sql('UPDATE transfers SET status = ? WHERE id = ?').params(status, transfer).update()

        then:
        thrown(DataIntegrityViolationException)

        where:
        inside | status
        true   | 'PENDING'
        true   | 'SETTLED'
        false  | 'COMPLETED'
    }

    def "an account of our own cannot store a balance"() {
        when:
        addBalance('fee_income_USD', 0, 'USD')

        then:
        thrown(DataIntegrityViolationException)
    }

    def "a customer account has a user"() {
        when:
        jdbc.sql("INSERT INTO accounts (id, bank) VALUES ('nobody', 'PARTNER')").update()

        then:
        thrown(DataIntegrityViolationException)
    }

    def "a quote has a receiver that fits its route: #change"() {
        given:
        def quote = createQuote(order(newAccount(1000), 10)).body.id

        when:
        jdbc.sql("UPDATE quotes SET $change WHERE id = ?".toString()).param(quote).update()

        then:
        thrown(DataIntegrityViolationException)

        where:
        change << [
                "receiver_account_id = 'acc_1'",
                'receiver_name = NULL',
                'bank = NULL',
                "bank = NULL, receiver_name = NULL, receiver_account_number = NULL, receiver_bank = NULL, receiver_account_id = 'unknown'"
        ]
    }

    def "the error of a refused quote does not have the name and the account number of the receiver"() {
        given:
        def receiver = [name: 'Zebedee Quux', accountNumber: 'DE89370400440532013000', bank: 'DEUTDEFF']
        def quote = createQuote(order(newAccount(1000), 10) + [counterparty: receiver]).body.id

        when:
        jdbc.sql('UPDATE quotes SET amount = 0 WHERE id = ?').param(quote).update()

        then:
        def refused = thrown(DataIntegrityViolationException)
        def logged = new StringWriter().tap { refused.printStackTrace(new PrintWriter(it)) }.toString()
        logged.contains('quotes')
        !logged.contains(receiver.name)
        !logged.contains(receiver.accountNumber)
    }

    def "an account of our own cannot be the #side of a quote"() {
        given:
        def quote = quote(newAccount(1000), newAccount(0), 10).body.id

        when:
        jdbc.sql("UPDATE quotes SET $column = 'fee_income_USD' WHERE id = ?".toString()).param(quote).update()

        then:
        thrown(DataIntegrityViolationException)

        where:
        side       | column
        'sender'   | 'account_id'
        'receiver' | 'receiver_account_id'
    }

    private void addToLedger(String id, String transfer, String kind, String resolves) {
        jdbc.sql('INSERT INTO ledger_transactions (id, transfer_id, kind, resolves_id) VALUES (?, ?, ?, ?)')
                .params(id.toString(), transfer, kind, resolves.toString()).update()
    }
}
