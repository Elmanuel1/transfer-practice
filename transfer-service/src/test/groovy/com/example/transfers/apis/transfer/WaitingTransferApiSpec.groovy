package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.CompletedTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.ScheduledTransfer
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import org.springframework.beans.factory.annotation.Autowired

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.function.Consumer

// Most of these tests save a transfer that waits. Only a failure between the two transactions would leave one.
class WaitingTransferApiSpec extends ApiSpecification {

    static final Instant SINCE = Instant.parse('2026-01-04T10:00:00Z')

    @Autowired
    TransferRepository repository

    @Autowired
    TransferService transfers

    @Autowired
    QuoteService quotes

    @Autowired
    Database database

    def "the database accepts #request of a #status transfer #route, and it is read as it was saved"() {
        given:
        def account = newAccount(1000)
        def quoteId = (route == 'inside' ? quote(account, newAccount(0), 10) : createQuote(order(account, 10))).body.id
        def id = UUID.randomUUID().toString()
        def waiting = null

        when:
        inTransaction { tx ->
            def quote = quotes.findForUpdate(tx, quoteId)
            waiting = make(id, quote, quote.price())
            repository.insert(tx, waiting)
        }

        then:
        transfers.find(id) == waiting
        [waiting.status().name(), waiting.request().name()] == [status, request]

        and: "the customer sees no failure, and the same quote finds the transfer again"
        [get("/transfers/$id"), createTransfer(quoteId)].every { it.body.id == id && it.body.status == status && !it.body.failure }
        balances(account) == [1000, 1000]

        where:
        status      | request   | route                   | make
        'PENDING'   | 'PAY'     | 'inside'                | { transferId, from, cost -> new FirstRequest.Pay(new CompletedTransfer(transferId, from, cost), SINCE) }
        'PENDING'   | 'SEND'    | 'through a bank'        | { transferId, from, cost -> new FirstRequest.Send(new BankTransfer.Pending(transferId, from, cost), SINCE) }
        'SCHEDULED' | 'SEND'    | 'inside'                | { transferId, from, cost -> new FirstRequest.Send(new ScheduledTransfer(transferId, from), SINCE) }
        'SCHEDULED' | 'SEND'    | 'through a bank'        | { transferId, from, cost -> new FirstRequest.Send(new ScheduledTransfer(transferId, from), SINCE) }
        'SCHEDULED' | 'DELIVER' | 'inside'                | { transferId, from, cost -> new WaitingTransfer.DeliverInside(new ScheduledTransfer(transferId, from), cost, SINCE) }
        'SCHEDULED' | 'RETURN'  | 'inside'                | { transferId, from, cost -> new WaitingTransfer.Return(new ScheduledTransfer(transferId, from), null, SINCE) }
        'SCHEDULED' | 'RETURN'  | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Return(new ScheduledTransfer(transferId, from), null, SINCE) }
        'PENDING'   | 'DELIVER' | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Deliver(new BankTransfer.Pending(transferId, from, cost), SINCE) }
        'PENDING'   | 'DELIVER' | 'that came back early'  | { transferId, from, cost -> new WaitingTransfer.Deliver(new BankTransfer.ReturnedEarly(transferId, from, cost, 'AC04'), SINCE) }
        'PENDING'   | 'RETURN'  | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Return(new BankTransfer.Pending(transferId, from, cost), 'AC04', SINCE) }
        'SETTLED'   | 'RETURN'  | 'through a bank'        | { transferId, from, cost -> new WaitingTransfer.Return(new BankTransfer.Settled(transferId, from, cost), 'AC04', SINCE) }
    }

    def "a transfer whose money could not move is saved, and its money moves later, once"() {
        given:
        def (from, to) = [newAccount(1000), newAccount(0)]
        def quoteId = quote(from, to, 100).body.id
        jdbc.sql('ALTER TABLE ledger_transactions ADD CONSTRAINT broken CHECK (FALSE) NOT VALID').update()

        when:
        def reply = createTransfer(quoteId)

        then: 'the customer gets an error, and the same quote finds the transfer'
        reply.status == 500
        def again = createTransfer(quoteId)
        again.with { [it.status, it.body.status, it.body.failure] } == [201, 'PENDING', null]
        [balances(from), balances(to)] == [[1000, 1000], [0, 0]]

        when:
        jdbc.sql('ALTER TABLE ledger_transactions DROP CONSTRAINT broken').update()
        2.times { transfers.carryOut(again.body.id, Duration.ZERO, Instant.now()) }

        then:
        createTransfer(quoteId).body.with { [it.id, it.status] } == [again.body.id, 'COMPLETED']
        [balances(from), balances(to)] == [[899, 899], [100, 100]]

        cleanup:
        jdbc.sql('ALTER TABLE ledger_transactions DROP CONSTRAINT IF EXISTS broken').update()
    }

    def "a bank event that comes before the bank was asked is 409 and does not use up its id"() {
        given:
        def id = pendingTransfer(newAccount(1000), 100)
        def pending = transfers.find(id)
        def waiting = new FirstRequest.Send(pending, SINCE)
        update(waiting)

        expect:
        bankEvent(id, 'SETTLED', "early-$id").status == 409
        transfers.find(id) == waiting

        when:
        update(pending)

        then:
        bankEvent(id, 'SETTLED', "early-$id").status == 200
        get("/transfers/$id").body.status == 'SETTLED'
    }

    def "a return that comes while the payment is not in the ledger yet gives the money back after it"() {
        given:
        def account = newAccount(1000)
        def id = pendingTransfer(account, 100)
        def held = balances(account)
        update(new WaitingTransfer.Deliver(transfers.find(id), SINCE))

        when:
        def reply = bankEvent(id, 'RETURNED', "return-$id", 'AC04')

        then:
        reply.status == 200
        bankEvent(id, 'RETURNED', "return-$id", 'AC04').status == 200
        transfers.find(id).with { [it.status().name(), it.request().name(), it.returnReceived()] } == ['PENDING', 'DELIVER', true]
        balances(account) == held

        when:
        recorded(id)

        then:
        transfers.find(id).with { [it.status().name(), it.request().name()] } == ['SETTLED', 'RETURN']
        balances(account) == [held[1], held[1]]

        when:
        recorded(id)

        then:
        get("/transfers/$id").body.with { [it.status, it.failure.code] } == ['RETURNED', 'AC04']
        jdbc.sql('SELECT waiting_for, waiting_since FROM transfers WHERE id = ?').param(id).query().singleRow().values() as List == [null, null]
        balances(account) == [held[1] + 100, held[1] + 100]
    }

    def "a scheduled transfer that waits is not sent again"() {
        given:
        def later = LocalDate.now(ZoneOffset.UTC).plusDays(2).toString()
        def quoteId = createQuote(order(newAccount(1000), 100) + [counterparty: [accountId: newAccount(0)], paymentDate: later]).body.id
        def scheduled = transfers.find(createTransfer(quoteId).body.id) as ScheduledTransfer
        def waiting = new WaitingTransfer.DeliverInside(scheduled, scheduled.price(), SINCE)
        update(waiting)

        when:
        transfers.sendScheduled(scheduled.id(), Instant.now())

        then:
        transfers.find(scheduled.id()) == waiting
    }

    private void update(Transfer transfer) {
        inTransaction { tx -> repository.update(tx, transfer) }
    }

    private void recorded(String id) {
        inTransaction { tx -> transfers.save(tx, (transfers.findForUpdate(tx, id) as WaitingTransfer).recorded(Instant.now())) }
    }

    private void inTransaction(Closure<?> work) {
        database.inTransaction(work as Consumer<DbTransaction>)
    }
}
