package com.example.transfers

import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.transfer.TransferStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

import java.time.OffsetDateTime

// What the tables refuse, whatever the code above them does.
class DatabaseRulesSpec extends ApiSpecification {

    static final OffsetDateTime NOW = OffsetDateTime.now()

    @Autowired
    PlatformTransactionManager transactions

    def "every bank and currency has the accounts that a transfer needs"() {
        expect:
        jdbc.sql("SELECT id FROM accounts WHERE kind <> 'CUSTOMER'").query(String).set() ==
                Currency.values().collectMany { currency ->
                    ["fee_income_$currency", "exchange_$currency", "in_transit_$currency"] +
                            Bank.values().collect { "bank_clearing_${it}_$currency" }
                }*.toString() as Set
    }

    def "a message about a transfer has its id and what it waits for, and nothing else"() {
        expect:
        jdbc.sql('SELECT pubname, tablename, attnames::text AS columns, rowfilter FROM pg_publication_tables').query().listOfRows()*.values()*.toList() ==
                [['waiting_transfers', 'transfers', '{id,waiting_for}', null]]
        jdbc.sql('SELECT pubinsert, pubupdate, pubdelete, pubtruncate, puballtables FROM pg_publication').query().singleRow().values().toList() ==
                [true, true, false, false, false]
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

    def "a transfer #route can wait only for what fits its status"() {
        given:
        def transfer = newTransfer(route)

        expect:
        def accepted = [TransferStatus.values()*.name(), ['PAY', 'SEND', 'DELIVER', 'RETURN']].combinations()
                .findAll { status, request -> brokenRule(transfer, [status: status, waiting_for: request, waiting_since: NOW]) == null }
        accepted as Set == allowed as Set

        where:
        route            | allowed
        'inside'         | [['PENDING', 'PAY'], ['SCHEDULED', 'SEND'], ['SCHEDULED', 'DELIVER'], ['SCHEDULED', 'RETURN']]
        'through a bank' | [['PENDING', 'SEND'], ['PENDING', 'DELIVER'], ['PENDING', 'RETURN'], ['SCHEDULED', 'SEND'], ['SCHEDULED', 'RETURN'], ['SETTLED', 'RETURN']]
    }

    def "a transfer through a bank with #columns breaks #rule"() {
        expect:
        brokenRule(newTransfer('through a bank'), columns) == rule

        where:
        columns                                                                               | rule
        [waiting_for: 'SEND']                                                                 | 'waiting_has_a_time'
        [waiting_since: NOW]                                                                  | 'waiting_has_a_time'
        [waiting_for: 'REFUND', waiting_since: NOW]                                           | 'waiting_fits_the_status'
        [waiting_for: '', waiting_since: NOW]                                                 | 'waiting_fits_the_status'
        [reason_code: 'AC04']                                                                 | 'only_a_failure_has_a_reason'
        [reason_code: 'AC04', waiting_for: 'DELIVER', waiting_since: NOW]                     | 'only_a_failure_has_a_reason'
        [reason_code: 'AC04', status: 'SCHEDULED', waiting_for: 'RETURN', waiting_since: NOW] | 'only_a_failure_has_a_reason'
        [reason_code: 'AC04', waiting_for: 'RETURN', waiting_since: NOW]                      | null
        [return_received: true, status: 'SETTLED']                                            | 'an_early_return_is_not_forgotten'
        [return_received: true, status: 'SETTLED', waiting_for: 'RETURN', waiting_since: NOW] | null
    }

    def "a payment #route that is rejected because of #reason breaks #rule"() {
        expect:
        brokenRule(newTransfer(route), [status: 'REJECTED', reason_code: reason]) == rule

        where:
        route            | reason | rule
        'inside'         | 'AM04' | null
        'inside'         | 'AB03' | null
        'inside'         | 'AC04' | 'status_fits_the_route'
        'inside'         | null   | 'status_fits_the_route'
        'through a bank' | 'AM04' | null
        'through a bank' | 'AB03' | null
        'through a bank' | 'AC04' | null
        'through a bank' | null   | null
    }

    private String newTransfer(String route) {
        def from = newAccount(1000)
        def created = route == 'inside' ? moveMoney(from, newAccount(0), 10) : sendOut(from, 10)
        assert created.status == 201
        created.body.id
    }

    // Other tests send the scheduled transfers of this database, so nothing stays changed.
    private String brokenRule(String transfer, Map<String, Object> columns) {
        def changes = columns.keySet().collect { "$it = :$it" }.join(', ')
        try {
            new TransactionTemplate(transactions).execute { transaction ->
                transaction.setRollbackOnly()
                def changed = jdbc.sql("UPDATE transfers SET $changes WHERE id = :id".toString()).params(columns + [id: transfer]).update()
                assert changed == 1
            }
            null
        } catch (DataIntegrityViolationException refused) {
            // Some refusals have no name, such as an empty value where one is needed.
            refused.rootCause.serverErrorMessage.with { it.constraint ?: it.message }
        }
    }

    private void addToLedger(String id, String transfer, String kind, String resolves) {
        jdbc.sql('INSERT INTO ledger_transactions (id, transfer_id, kind, resolves_id) VALUES (?, ?, ?, ?)')
                .params(id.toString(), transfer, kind, resolves.toString()).update()
    }
}
