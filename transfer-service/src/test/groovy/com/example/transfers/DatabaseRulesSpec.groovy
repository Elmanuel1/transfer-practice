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

    def "a message about a transfer has its id and what it waits for, and nothing else"() {
        expect:
        jdbc.sql('SELECT pubname, tablename, attnames::text AS columns, rowfilter FROM pg_publication_tables').query().listOfRows()*.values()*.toList() ==
                [['waiting_transfers', 'transfers', '{id,waiting_for}', null]]
        jdbc.sql('SELECT pubinsert, pubupdate, pubdelete, pubtruncate, puballtables FROM pg_publication').query().singleRow().values().toList() ==
                [true, true, false, false, false]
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
        true   | 'IN_PROGRESS'
        true   | 'SETTLED'
        false  | 'COMPLETED'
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
        def accepted = [TransferStatus.values()*.name(), ['PAY', 'SEND', 'SEND_TO_BANK', 'RESULT', 'DELIVER', 'RETURN']].combinations()
                .findAll { status, request -> brokenRule(transfer, [status: status, waiting_for: request, waiting_since: NOW]) == null }
        accepted as Set == allowed as Set

        where:
        route            | allowed
        'inside'         | [['PENDING', 'PAY'], ['SCHEDULED', 'SEND'], ['SCHEDULED', 'DELIVER'], ['SCHEDULED', 'RETURN']]
        'through a bank' | [['PENDING', 'SEND'], ['PENDING', 'DELIVER'], ['PENDING', 'RETURN'], ['IN_PROGRESS', 'SEND_TO_BANK'], ['IN_PROGRESS', 'RESULT'], ['IN_PROGRESS', 'DELIVER'], ['IN_PROGRESS', 'RETURN'], ['SCHEDULED', 'SEND'], ['SCHEDULED', 'RETURN'], ['SETTLED', 'RETURN']]
    }

    def "a transfer through a bank with #columns breaks #rule"() {
        expect:
        brokenRule(newTransfer('through a bank'), columns) == rule

        where:
        columns                                                                               | rule
        [waiting_for: 'DELIVER']                                                              | 'waiting_has_a_time'
        [status: 'SETTLED', waiting_since: NOW]                                               | 'waiting_has_a_time'
        [waiting_for: 'REFUND', waiting_since: NOW]                                           | 'waiting_fits_the_status'
        [waiting_for: '', waiting_since: NOW]                                                 | 'waiting_fits_the_status'
        [status: 'IN_PROGRESS']                                                               | 'in_progress_waits'
        [status: 'SETTLED', reason_code: 'AC04']                                              | 'only_a_failure_has_a_reason'
        [reason_code: 'AC04', waiting_for: 'DELIVER', waiting_since: NOW]                     | 'only_a_failure_has_a_reason'
        [reason_code: 'AC04', status: 'SCHEDULED', waiting_for: 'RETURN', waiting_since: NOW] | 'only_a_failure_has_a_reason'
        [reason_code: 'AC04', waiting_for: 'RETURN', waiting_since: NOW]                      | null
        [return_received: true, status: 'SETTLED']                                            | 'an_early_return_is_not_forgotten'
        [return_received: true, status: 'SETTLED', waiting_for: 'RETURN', waiting_since: NOW] | null
    }

    def "a wish to cancel is saved only while it leads to CANCELLED, and a refusal of it never is there"() {
        given:
        def transfer = newTransfer('through a bank')
        def possible = { cancellation ->
            [TransferStatus.values()*.name(), [null, 'SEND', 'SEND_TO_BANK', 'RESULT', 'DELIVER', 'RETURN']].combinations().findAll { status, request ->
                def state = [status: status, waiting_for: request, waiting_since: request ? NOW : null]
                brokenRule(transfer, state) == null && brokenRule(transfer, state + [cancellation: cancellation]) != 'cancellation_fits_the_status'
            } as Set
        }

        expect:
        possible('REQUESTED') == [['CANCELLED', null], ['PENDING', 'SEND'], ['SCHEDULED', 'SEND'], ['SCHEDULED', 'RETURN'], ['IN_PROGRESS', 'SEND_TO_BANK'],
                                  ['IN_PROGRESS', 'RESULT'], ['IN_PROGRESS', 'RETURN']] as Set
        possible(null) - possible('REJECTED') == [['CANCELLED', null]] as Set
        brokenRule(transfer, [cancellation: 'ACCEPTED']) == 'cancellation_fits_the_status'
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

    // The row waits for nothing, unless the columns say so. Other tests use this database, so nothing stays changed.
    private String brokenRule(String transfer, Map<String, Object> changed) {
        def columns = [waiting_for: null, waiting_since: null] + changed
        def changes = columns.keySet().collect { "$it = :$it" }.join(', ')
        try {
            new TransactionTemplate(transactions).execute { transaction ->
                transaction.setRollbackOnly()
                def rows = jdbc.sql("UPDATE transfers SET $changes WHERE id = :id".toString()).params(columns + [id: transfer]).update()
                assert rows == 1
            }
            null
        } catch (DataIntegrityViolationException refused) {
            // Some refusals have no name, such as an empty value where one is needed.
            refused.rootCause.serverErrorMessage.with { it.constraint ?: it.message }
        }
    }
}
