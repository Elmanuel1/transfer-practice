package com.example.transfers.apis.transfer

import com.example.ledger.LedgerAppRunner
import com.example.ledgerclient.clients.LedgerClient
import com.example.ledgerclient.models.ledger.LedgerAnswer
import com.example.transfers.LedgerComparison
import com.example.transfers.SampleData
import com.example.transfers.clients.LedgerRequestMapper
import com.example.transfers.config.Job
import com.example.transfers.config.Metrics
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.transfer.BankRequest
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.Cancellation
import com.example.transfers.models.transfer.CompletedTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.ScheduledTransfer
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.TransferStatus
import com.example.transfers.models.transfer.WaitingForBank
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import com.example.transfers.services.waitingtransfer.WaitingTransferService
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Consumer

// The whole app with the real ledger. The timer does nothing here after the start: the tests run the job themselves.
@SpringBootTest(properties = ['manual-confirm.every=1h', 'transfers.send-due-every=1h'])
class ManualConfirmSpec extends Specification {

    static final Counterparty BEN = new Counterparty.OurAccount('acc_2')
    static final Closure<Transfer> SEND = { id, quote, since -> new FirstRequest.Send(new BankTransfer.InProgress(id, quote, quote.price()), since) }
    static final Closure<Transfer> SEND_LATER = { id, quote, since -> new FirstRequest.Send(new ScheduledTransfer(id, quote), since) }
    static final Closure<Transfer> DELIVER = { id, quote, since -> new WaitingTransfer.Deliver(new BankTransfer.InProgress(id, quote, quote.price()), since) }

    @DynamicPropertySource
    static void ledger(DynamicPropertyRegistry settings) {
        LedgerAppRunner.useIn(settings)
    }

    @Autowired
    @Qualifier('confirmJob')
    Job job

    @Autowired
    TransferService transfers

    @Autowired
    TransferRepository repository

    @Autowired
    QuoteService quotes

    @Autowired
    LedgerClient ledger

    @Autowired
    JdbcClient jdbc

    @Autowired
    Database database

    @Autowired
    MeterRegistry registry

    def cleanup() {
        LedgerAppRunner.booksAreRight()
        LedgerComparison.agree(jdbc, LedgerAppRunner.JDBC)
        jdbc.sql('DELETE FROM transfers').update()
    }

    def "a payment that the ledger recorded, but whose answer got lost, moves on"() {
        given:
        def id = waiting(6, SEND)
        ledger.record(id, request(id))
        def timer = registry.get('transfer.requests.duration').tags('request', 'SEND', 'first', 'true').timer()
        def before = [timer.count(), timer.totalTime(TimeUnit.MINUTES)]

        when:
        job.run()

        then:
        (transfers.find(id) as WaitingForBank).request() == BankRequest.SEND_TO_BANK
        timer.count() == before[0] + 1
        (timer.totalTime(TimeUnit.MINUTES) - before[1]) as int == 6
    }

    def "money that was taken for a bank payment, but is only found after 15 minutes, goes back once"() {
        given:
        def id = waiting(16, SEND)
        ledger.record(id, request(id))

        when:
        job.run()

        then:
        with(transfers.find(id) as WaitingTransfer.Return) {
            status().name() == 'IN_PROGRESS'
            reasonCode() == 'AB03'
        }

        when: "transfer-consumer gives it back, and is told twice"
        2.times { transfers.carryOut(id, Duration.ZERO, Duration.ofMinutes(15), Instant.now()) }

        then: "with the fee"
        with(transfers.find(id) as BankTransfer.Rejected) { reasonCode() == 'AB03' }
        LedgerAppRunner.JDBC.sql('SELECT sum(e.amount) FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id WHERE t.client_id = ? AND e.account_id = ?')
                .params(id, 'acc_1').query(BigDecimal).single() == 0
    }

    def "a #status transfer that was cancelled while #minutes minutes went by without an answer is given back"() {
        given:
        def id = waiting(minutes, make)
        def late = request(id)
        transfers.cancel(id, Instant.now())
        if (recorded) {
            ledger.record(id, late)
        }

        when:
        job.run()
        transfers.carryOut(id, Duration.ZERO, Duration.ofMinutes(15), Instant.now())

        then: "a ledger that never took the money rejects both"
        transfers.find(id).with { [it.status(), it.cancellation()] } == (recorded
                ? [TransferStatus.CANCELLED, Cancellation.REQUESTED]
                : [TransferStatus.REJECTED, Cancellation.REJECTED])

        where:
        status      | minutes | recorded | make
        'PENDING'   | 6       | true     | SEND
        'PENDING'   | 16      | true     | SEND
        'PENDING'   | 16      | false    | SEND
        'SCHEDULED' | 16      | true     | SEND_LATER
        'SCHEDULED' | 16      | false    | SEND_LATER
    }

    def "money that moved to another customer stays there, also when it is only found after 15 minutes"() {
        given:
        def id = waiting(16, { transferId, quote, since -> new FirstRequest.Pay(new CompletedTransfer(transferId, quote, quote.price()), since) }, BEN)
        ledger.record(id, request(id))

        when:
        job.run()

        then:
        transfers.find(id) instanceof CompletedTransfer
    }

    def "a payment that the ledger refused is rejected with the reason of the ledger"() {
        given:
        def id = waiting(6, SEND, SampleData.ADA, 5000)
        assert ledger.record(id, request(id)) instanceof LedgerAnswer.Refused

        when:
        job.run()

        then:
        with(transfers.find(id) as BankTransfer.Rejected) { reasonCode() == 'AM04' }
    }

    def "a first request that never reached the ledger is closed after 15 minutes, and a late call takes no money"() {
        given:
        def id = waiting(16, SEND)
        def late = request(id)

        when:
        job.run()

        then:
        with(transfers.find(id) as BankTransfer.Rejected) { reasonCode() == 'AB03' }
        ledger.record(id, late) == new LedgerAnswer.Refused(LedgerAnswer.Reason.CLOSED)
    }

    def "#request that the ledger does not have after #minutes minutes is saved again as it is, and still possible"() {
        given:
        def id = waiting(minutes, make)
        def waiting = transfers.find(id)
        def before = version(id)

        when:
        job.run()

        then: "the new version of the row makes a message"
        transfers.find(id) == waiting
        version(id) != before
        LedgerAppRunner.JDBC.sql('SELECT count(*) FROM refused_payments WHERE client_id = ?').param(id).query(Integer).single() == 0

        where:
        request             | minutes | make
        'a first request'   | 14      | SEND
        'a later request'   | 6       | DELIVER
        'a later request'   | 2000    | DELIVER
    }

    def "a request that waits for less than 5 minutes is left alone"() {
        given:
        def id = waiting(4, SEND)
        def before = version(id)

        when:
        job.run()

        then:
        version(id) == before
    }

    def "a transfer that waits for its bank is not asked for at the ledger, and is not overdue there"() {
        given:
        def id = waiting(2000) { transferId, quote, since -> new WaitingForBank(new BankTransfer.InProgress(transferId, quote, quote.price()), request, since) }
        def before = version(id)

        when:
        job.run()

        then:
        version(id) == before
        ['PAY', 'SEND', 'DELIVER', 'RETURN'].every { overdue(it) == 0 }

        where:
        request << BankRequest.values()
    }

    def "a request that the ledger has with another amount keeps waiting"() {
        given:
        def id = waiting(6, SEND)
        ledger.record(id, request(waiting(0, SEND, SampleData.ADA, 11)))
        def waiting = transfers.find(id)

        when:
        job.run()

        then:
        transfers.find(id) == waiting
    }

    def "one run asks for more requests than one call takes"() {
        given:
        def ids = (1..101).collect { waiting(16, SEND) }
        def closed = registry.get('ledger.calls').tags('call', 'Confirm', 'result', 'refused').counter()
        def before = closed.count()

        when:
        job.run()

        then:
        ids.every { transfers.find(it) instanceof BankTransfer.Rejected }
        closed.count() == before + 101
    }

    def "two instances at the same moment move the transfer on once"() {
        given:
        def id = waiting(6, { transferId, quote, since -> new FirstRequest.Pay(new CompletedTransfer(transferId, quote, quote.price()), since) }, BEN)
        ledger.record(id, request(id))
        def start = new CyclicBarrier(2)
        def instances = Executors.newFixedThreadPool(2)

        when:
        (1..2).collect { instances.submit { start.await(); job.run() } }*.get(30, TimeUnit.SECONDS)

        then:
        transfers.find(id) instanceof CompletedTransfer

        cleanup:
        instances?.shutdownNow()
    }

    def "#request of a #status transfer is overdue after #limit minutes"() {
        given:
        waiting(limit - 1, make, to)
        def before = overdue(request)

        when:
        waiting(limit + 1, make, to)

        then:
        [before, overdue(request)] == [0, 1]

        where: "its limit, and 6 minutes for the job"
        request   | status        | limit | to          | make
        'SEND'    | 'PENDING'     | 21    | SampleData.ADA | SEND
        'DELIVER' | 'IN_PROGRESS' | 11    | SampleData.ADA | DELIVER
        'DELIVER' | 'SCHEDULED'   | 21    | BEN         | { id, quote, since -> new WaitingTransfer.DeliverInside(new ScheduledTransfer(id, quote), quote.price(), since) }
        'RETURN'  | 'SCHEDULED'   | 11    | BEN         | { id, quote, since -> new WaitingTransfer.Return(new ScheduledTransfer(id, quote), null, since) }
    }

    def "an answer that cannot be saved does not stop the next one"() {
        given:
        def broken = Mock(TransferService)
        def waitingTransfers = Mock(WaitingTransferService)
        def confirm = new WaitingTransferConfirm(waitingTransfers, broken, new Metrics(new SimpleMeterRegistry()))
        def (first, second) = [waiting(6, SEND), waiting(6, SEND)].collect { transfers.find(it) as WaitingTransfer }
        def recorded = new LedgerAnswer.Recorded()
        def (since, closeBefore) = [Instant.now(), Instant.now() - Duration.ofMinutes(15)]

        when:
        confirm.confirm(since, closeBefore, 2)

        then:
        1 * waitingTransfers.findWaiting(since, '', 2) >> [first, second]
        1 * waitingTransfers.confirm([first, second], closeBefore) >> [(first.id()): recorded, (second.id()): recorded]
        1 * broken.saveAnswer(first, recorded, closeBefore, _ as Instant) >> { throw new IllegalStateException('the row is locked') }
        1 * broken.saveAnswer(second, recorded, closeBefore, _ as Instant) >> Optional.empty()
        1 * waitingTransfers.findWaiting(since, second.id(), 2) >> []
    }

    private String waiting(int minutes, Closure<Transfer> make, Counterparty to = SampleData.ADA, BigDecimal amount = 1) {
        def id = UUID.randomUUID().toString()
        def since = Instant.now().minus(Duration.ofMinutes(minutes)).truncatedTo(ChronoUnit.MICROS)
        def quoteId = quotes.create(UUID.randomUUID().toString(), SampleData.order('acc_1', amount, to), Instant.now()).id()
        database.inTransaction({ tx -> repository.insert(tx, make(id, quotes.find(quoteId), since)) } as Consumer<DbTransaction>)
        id
    }

    private request(String id) {
        LedgerRequestMapper.toRequest(transfers.find(id) as WaitingTransfer)
    }

    // PostgreSQL gives a row a new one each time it is saved.
    private String version(String id) {
        jdbc.sql('SELECT xmin::text FROM transfers WHERE id = ?').param(id).query(String).single()
    }

    private int overdue(String request) {
        registry.get('transfer.requests.overdue').tag('request', request).gauge().value() as int
    }
}
