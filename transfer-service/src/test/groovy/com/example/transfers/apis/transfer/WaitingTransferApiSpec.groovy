package com.example.transfers.apis.transfer

import com.example.ledger.LedgerAppRunner
import com.example.transfers.ApiSpecification
import com.example.transfers.exception.LedgerDidNotAnswerException
import com.example.transfers.models.transfer.BankRequest
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.CompletedTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.ScheduledTransfer
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.WaitingForBank
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import org.springframework.beans.factory.annotation.Autowired

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// Most of these tests save a transfer that waits themselves.
class WaitingTransferApiSpec extends ApiSpecification {

    static final Instant SINCE = Instant.parse('2026-01-04T10:00:00Z')

    @Autowired
    TransferRepository transferRepository

    @Autowired
    QuoteService quoteService

    def "the database accepts #request of a #status transfer #route, and it is read as it was saved"() {
        given:
        def account = newAccount(1000)
        def quoteId = (route == 'inside' ? quote(account, newAccount(0), 10) : createQuote(order(account, 10))).body.id
        def id = UUID.randomUUID().toString()
        def waiting = null

        when:
        inTransaction { tx ->
            def quote = quoteService.find(quoteId)
            waiting = make(id, quote, quote.price())
            transferRepository.insert(tx, waiting)
        }

        then:
        transferService.find(id) == waiting
        [waiting.status().name(), waiting.request().name()] == [status, request]

        and: "the customer sees no failure, and the same quote finds the transfer again"
        [get("/transfers/$id"), createTransfer(quoteId)].every { it.body.id == id && it.body.status == (status == 'PENDING' ? 'IN_PROGRESS' : status) && !it.body.failure }
        balances(account) == [1000, 1000]

        where:
        status        | request   | route                   | make
        'PENDING'     | 'PAY'     | 'inside'                | { transferId, from, cost -> new FirstRequest.Pay(new CompletedTransfer(transferId, from, cost), SINCE) }
        'PENDING'     | 'SEND'    | 'through a bank'        | { transferId, from, cost -> new FirstRequest.Send(new BankTransfer.InProgress(transferId, from, cost), SINCE) }
        'SCHEDULED'   | 'SEND'    | 'inside'                | { transferId, from, cost -> new FirstRequest.Send(new ScheduledTransfer(transferId, from), SINCE) }
        'SCHEDULED'   | 'SEND'    | 'through a bank'        | { transferId, from, cost -> new FirstRequest.Send(new ScheduledTransfer(transferId, from), SINCE) }
        'SCHEDULED'   | 'DELIVER' | 'inside'                | { transferId, from, cost -> new WaitingTransfer.DeliverInside(new ScheduledTransfer(transferId, from), cost, SINCE) }
        'SCHEDULED'   | 'RETURN'  | 'inside'                | { transferId, from, cost -> new WaitingTransfer.Return(new ScheduledTransfer(transferId, from), null, SINCE) }
        'SCHEDULED'   | 'RETURN'  | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Return(new ScheduledTransfer(transferId, from), null, SINCE) }
        'IN_PROGRESS' | 'SEND_TO_BANK' | 'through a bank'   | { transferId, from, cost -> new WaitingForBank(new BankTransfer.InProgress(transferId, from, cost), BankRequest.SEND_TO_BANK, SINCE) }
        'IN_PROGRESS' | 'RESULT'  | 'through a bank'        | { transferId, from, cost -> new WaitingForBank(new BankTransfer.InProgress(transferId, from, cost), BankRequest.RESULT, SINCE) }
        'IN_PROGRESS' | 'DELIVER' | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Deliver(new BankTransfer.InProgress(transferId, from, cost), SINCE) }
        'IN_PROGRESS' | 'DELIVER' | 'that came back early'  | { transferId, from, cost -> new WaitingTransfer.Deliver(new BankTransfer.ReturnedEarly(transferId, from, cost, 'AC04', null), SINCE) }
        'IN_PROGRESS' | 'RETURN'  | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Return(new BankTransfer.InProgress(transferId, from, cost), 'AC04', SINCE) }
        'SETTLED'     | 'RETURN'  | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Return(new BankTransfer.Settled(transferId, from, cost, null), 'AC04', SINCE) }
    }

    def "a transfer that the ledger could not save waits, and its money moves later, once"() {
        given:
        def (from, to) = [newAccount(1000), newAccount(0)]
        def quoteId = quote(from, to, 100).body.id
        LedgerAppRunner.JDBC.sql('ALTER TABLE ledger_transactions ADD CONSTRAINT broken CHECK (FALSE) NOT VALID').update()

        when:
        def reply = createTransfer(quoteId)

        then: 'the same quote finds the transfer again'
        reply.with { [it.status, it.body.status, it.body.failure] } == [201, 'IN_PROGRESS', null]
        createTransfer(quoteId).body == reply.body
        [balances(from), balances(to)] == [[1000, 1000], [0, 0]]

        when: 'transfer-consumer tries again too early'
        carryOut(reply.body.id)

        then:
        thrown(LedgerDidNotAnswerException)
        get("/transfers/${reply.body.id}").body.status == 'IN_PROGRESS'

        when:
        LedgerAppRunner.JDBC.sql('ALTER TABLE ledger_transactions DROP CONSTRAINT broken').update()
        2.times { carryOut(reply.body.id) }

        then:
        createTransfer(quoteId).body.with { [it.id, it.status] } == [reply.body.id, 'COMPLETED']
        [balances(from), balances(to)] == [[899, 899], [100, 100]]

        cleanup:
        LedgerAppRunner.JDBC.sql('ALTER TABLE ledger_transactions DROP CONSTRAINT IF EXISTS broken').update()
    }

    def "#event is saved at once, and the money moves when the ledger did it"() {
        given:
        def account = newAccount(1000)
        def id = pendingTransfer(account, 100)

        when:
        saveBankReport(id, event, 'AC01')

        then: 'the customer sees no change yet, and the reason of the bank waits too'
        (transferService.find(id) as WaitingTransfer).request().name() == request
        get("/transfers/$id").body.with { [it.status, it.failure] } == ['IN_PROGRESS', null]
        balances(account) == [1000, 899]

        when:
        carryOut(id)

        then:
        get("/transfers/$id").body.with { [it.status, it.failure?.code] } == [status, reason]
        balances(account) == [balance, balance]

        where:
        event      | request   | status     | reason | balance
        'PAID'     | 'DELIVER' | 'SETTLED'  | null   | 899
        'NOT_PAID' | 'RETURN'  | 'REJECTED' | 'AC01' | 1000
    }

    def "a return of a settled payment shows its reason when the money is back"() {
        given:
        def account = newAccount(1000)
        def id = pendingTransfer(account, 100)
        bankReports(id, 'PAID')

        when:
        saveBankReport(id, 'RETURNED', 'AC04')

        then:
        get("/transfers/$id").body.with { [it.status, it.failure] } == ['SETTLED', null]
        balances(account) == [899, 899]

        when:
        carryOut(id)

        then:
        get("/transfers/$id").body.with { [it.status, it.failure.code] } == ['RETURNED', 'AC04']
        balances(account) == [999, 999]
    }

    def "a return that comes while the payment is not in the ledger yet gives the money back after it"() {
        given:
        def account = newAccount(1000)
        def id = pendingTransfer(account, 100)
        def held = balances(account)

        when:
        saveBankReport(id, 'PAID')
        saveBankReport(id, 'RETURNED', 'AC04')

        then:
        transferService.find(id).with { [it.status().name(), it.request().name(), it.returnReceived()] } == ['IN_PROGRESS', 'DELIVER', true]
        balances(account) == held

        when:
        transferService.carryOut(id, Duration.ZERO, Duration.ofDays(1), Instant.now())

        then:
        transferService.find(id).with { [it.status().name(), it.request().name()] } == ['SETTLED', 'RETURN']
        balances(account) == [held[1], held[1]]

        when:
        transferService.carryOut(id, Duration.ZERO, Duration.ofDays(1), Instant.now())

        then:
        get("/transfers/$id").body.with { [it.status, it.failure.code] } == ['RETURNED', 'AC04']
        jdbc.sql('SELECT waiting_for, waiting_since FROM transfers WHERE id = ?').param(id).query().singleRow().values() as List == [null, null]
        balances(account) == [held[1] + 100, held[1] + 100]
    }

    def "a scheduled transfer that waits is not sent again"() {
        given:
        def later = LocalDate.now(ZoneOffset.UTC).plusDays(2).toString()
        def quoteId = createQuote(order(newAccount(1000), 100) + [counterparty: [accountId: newAccount(0)], paymentDate: later]).body.id
        def scheduled = transferService.find(createTransfer(quoteId).body.id) as ScheduledTransfer
        def waiting = new WaitingTransfer.DeliverInside(scheduled, scheduled.price(), SINCE)
        update(waiting)

        when:
        transferService.sendScheduled(scheduled.id(), Instant.now())

        then:
        transferService.find(scheduled.id()) == waiting
    }

    private void update(Transfer transfer) {
        inTransaction { tx -> transferRepository.update(tx, transfer) }
    }
}
