package com.example.transfers.apis.transfer

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.LedgerApps
import com.example.ledgerclient.clients.LedgerClient
import com.example.transfers.BothSides
import com.example.transfers.PostgresDatabase
import com.example.transfers.Samples
import com.example.transfers.clients.LedgerRequestMapper
import com.example.transfers.config.RequestHandler
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.exception.RequestTooRecentException
import com.example.transfers.exception.TransferNotFoundException
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.transfer.BankRequest
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.CompletedTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.WaitingForBank
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Consumer

// The whole app without Kafka: the tests of the module retries show how a message gets to the handler.
@SpringBootTest(properties = ['spring.kafka.admin.auto-create=false', 'spring.kafka.listener.auto-startup=false'])
class WaitingTransferHandlerSpec extends Specification {

    static final Counterparty BEN = new Counterparty.OurAccount('acc_2')

    @DynamicPropertySource
    static void ledger(DynamicPropertyRegistry settings) {
        LedgerApps.useIn(settings)
    }

    @Autowired
    RequestHandler handler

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
        LedgerApps.booksAreRight()
        BothSides.agree(jdbc, LedgerApps.JDBC)
    }

    def "it uses the settings of the app"() {
        expect:
        handler.topic() == 'transfers.public.transfers'
        handler.delays() == [Duration.ofSeconds(30), Duration.ofMinutes(3)]
        handler.requests() == ['PAY', 'SEND', 'DELIVER', 'RETURN'] as Set
    }

    def "a payment inside moves the money once, however often its message arrives"() {
        given:
        def id = waiting(BEN) { transferId, quote -> new FirstRequest.Pay(new CompletedTransfer(transferId, quote, quote.price()), ago(6)) }
        def before = [usd('acc_1'), usd('acc_2')]

        when:
        3.times { handler.handle(id) }

        then:
        transfers.find(id) instanceof CompletedTransfer
        [usd('acc_1'), usd('acc_2')] == [[before[0][0] - 10.1, before[0][1] - 10.1], [before[1][0] + 10, before[1][1] + 10]]
    }

    def "when the answer of the ledger got lost, the next message gets it, and the money does not move again"() {
        given:
        def id = waiting(BEN) { transferId, quote -> new FirstRequest.Pay(new CompletedTransfer(transferId, quote, quote.price()), ago(6)) }
        ledger.record(id, LedgerRequestMapper.toRequest(transfers.find(id) as WaitingTransfer))
        def moved = usd('acc_1')

        when:
        handler.handle(id)

        then:
        transfers.find(id) instanceof CompletedTransfer
        usd('acc_1') == moved
    }

    def "the message of a transfer that waits for its bank changes nothing, and the ledger is not asked"() {
        given:
        def id = waiting { transferId, quote ->
            new WaitingForBank(new BankTransfer.InProgress(transferId, quote, quote.price()), BankRequest.SEND_TO_BANK, ago(6))
        }
        def before = [transfers.find(id), usd('acc_1')]

        when:
        handler.handle(id)

        then:
        [transfers.find(id), usd('acc_1')] == before
        LedgerApps.JDBC.sql('SELECT count(*) FROM ledger_transactions WHERE client_id = ?').param(id).query(Integer).single() == 0
    }

    def "a request that the ledger cannot do keeps waiting, and its message is not tried again"() {
        given: "a payment that no send came before"
        def id = waiting { transferId, quote -> new WaitingTransfer.Deliver(new BankTransfer.InProgress(transferId, quote, quote.price()), ago(6)) }
        def errors = registry.get('ledger.calls').tags('call', 'Record', 'result', 'error').counter()
        def before = [errors.count(), usd('acc_1')]
        def log = new ListAppender<ILoggingEvent>()
        log.start()
        def logger = LoggerFactory.getLogger('com.example.transfers.services.transfer') as Logger
        logger.addAppender(log)

        when:
        handler.handle(id)

        then:
        noExceptionThrown()
        def lines = log.list.findAll { it.level == Level.ERROR }*.formattedMessage
        lines.size() == 1
        lines[0].startsWith("The ledger cannot do DELIVER of transfer $id, which keeps waiting: ")
        transfers.find(id) instanceof WaitingTransfer.Deliver
        [errors.count(), usd('acc_1')] == [before[0] + 1, before[1]]

        cleanup:
        logger?.detachAppender(log)
    }

    def "two instances with the same message carry it out once"() {
        given:
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.InProgress(transferId, quote, quote.price()), ago(6)) }
        def before = usd('acc_1')
        def together = new CyclicBarrier(2)
        def instances = Executors.newFixedThreadPool(2)

        when:
        (1..2).collect { instances.submit { together.await(); handler.handle(id) } }*.get()

        then:
        transfers.find(id) instanceof BankTransfer.InProgress
        usd('acc_1') == [before[0], before[1] - 10.1]

        cleanup:
        instances?.shutdownNow()
    }

    def "a first request of #age seconds is left to the call that made it"() {
        given:
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.InProgress(transferId, quote, quote.price()), ago(age)) }
        def before = usd('acc_1')

        when:
        handler.handle(id)

        then:
        thrown(RequestTooRecentException)
        transfers.find(id) instanceof WaitingTransfer
        usd('acc_1') == before

        where:
        age << [0, 3]
    }

    def "a first request that waits for more than 15 minutes is left to the job that can close it"() {
        given:
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.InProgress(transferId, quote, quote.price()), ago(901)) }
        def before = usd('acc_1')

        when:
        handler.handle(id)

        then:
        transfers.find(id) instanceof WaitingTransfer
        usd('acc_1') == before
    }

    def "with too little money the transfer is rejected, and nothing moves"() {
        given:
        def id = waiting(BEN, 5000) { transferId, quote -> new FirstRequest.Pay(new CompletedTransfer(transferId, quote, quote.price()), ago(6)) }
        def before = [usd('acc_1'), usd('acc_2')]

        when:
        handler.handle(id)

        then:
        with(transfers.find(id) as BankTransfer.Rejected) { reasonCode() == 'AM04' }
        [usd('acc_1'), usd('acc_2')] == before
    }

    def "a later request is carried out at once"() {
        given:
        def id = sent()
        def held = usd('acc_1')
        update(id) { pending -> new WaitingTransfer.Deliver(pending, ago(0)) }

        when:
        handler.handle(id)

        then:
        transfers.find(id) instanceof BankTransfer.Settled
        usd('acc_1') == [held[0] - 10.1, held[1]]
    }

    def "it reports #expected seconds for a #request that began to wait #age seconds ago"() {
        given:
        def id = request == 'SEND' ? null : sent()
        def timer = duration(request, request == 'SEND')
        def before = [timer.count(), timer.totalTime(TimeUnit.SECONDS)]

        when:
        if (id == null) {
            id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.InProgress(transferId, quote, quote.price()), ago(age)) }
        } else {
            update(id) { pending -> new WaitingTransfer.Deliver(pending, ago(age)) }
        }
        handler.handle(id)

        then: "a clock that is ahead, the last case, counts as no time"
        timer.count() == before[0] + 1
        ((timer.totalTime(TimeUnit.SECONDS) - before[1]) as int) in expected..(expected + 30)

        and: "with the limits of the settings"
        timer.takeSnapshot().histogramCounts()*.bucket(TimeUnit.SECONDS).containsAll([0.005d, 300d])

        where:
        request   | age | expected
        'SEND'    | 60  | 60
        'DELIVER' | 60  | 60
        'DELIVER' | -60 | 0
    }

    def "a message about a transfer that does not exist fails, so it is tried again"() {
        when:
        handler.handle('missing')

        then:
        thrown(TransferNotFoundException)
    }

    def "a return that arrives while the payment is carried out is kept, and follows"() {
        given: "a bank event that has the row and is not saved yet"
        def id = sent()
        def held = usd('acc_1')
        update(id) { pending -> new WaitingTransfer.Deliver(pending, ago(6)) }
        def hasLock = new CountDownLatch(1)
        def finish = new CountDownLatch(1)
        def instances = Executors.newFixedThreadPool(2)

        when:
        def event = instances.submit {
            inTransaction { tx ->
                def waiting = transfers.findForUpdate(tx, id)
                hasLock.countDown()
                finish.await(20, TimeUnit.SECONDS)
                transfers.update(tx, waiting.apply(BankEventType.RETURNED, 'AC04', Instant.now()))
            }
        }
        hasLock.await(10, TimeUnit.SECONDS)
        def carriedOut = instances.submit { handler.handle(id) }

        then: "the handler waits for the row"
        new PollingConditions(timeout: 10).eventually {
            assert PostgresDatabase.OWNER.sql('SELECT count(*) FROM pg_locks WHERE NOT granted').query(Long).single() > 0
        }

        when:
        finish.countDown()
        event.get(10, TimeUnit.SECONDS)
        carriedOut.get(10, TimeUnit.SECONDS)

        then:
        with(transfers.find(id) as WaitingTransfer.Return) { before() instanceof BankTransfer.Settled }
        usd('acc_1') == [held[0] - 10.1, held[1]]

        when: "the message of its next request"
        handler.handle(id)

        then:
        with(transfers.find(id) as BankTransfer.Returned) { reasonCode() == 'AC04' }
        usd('acc_1') == [held[0] - 0.1, held[1] + 10]

        cleanup:
        instances?.shutdownNow()
    }

    /** Held for a bank, and waiting for nothing. */
    private String sent() {
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.InProgress(transferId, quote, quote.price()), ago(6)) }
        handler.handle(id)
        id
    }

    private String waiting(Counterparty to = Samples.ADA, BigDecimal amount = 10, Closure<Transfer> make) {
        def id = UUID.randomUUID().toString()
        def quoteId = quotes.create(UUID.randomUUID().toString(), Samples.order('acc_1', amount, to), Instant.now()).id()
        inTransaction { tx -> repository.insert(tx, make(id, quotes.findForUpdate(tx, quoteId))) }
        id
    }

    private void update(String id, Closure<Transfer> change) {
        inTransaction { tx -> repository.update(tx, change(transfers.findForUpdate(tx, id))) }
    }

    private void inTransaction(Closure<?> work) {
        database.inTransaction(work as Consumer<DbTransaction>)
    }

    private List<BigDecimal> usd(String account) {
        ledger.findBalancesWithPosted(account).find { it.currency() == Currency.USD }.with { [it.posted().get(), it.available()] }
    }

    private Timer duration(String request, boolean first) {
        registry.get('transfer.requests.duration').tags('request', request, 'first', first.toString()).timer()
    }

    private static Instant ago(int seconds) {
        Instant.now().minusSeconds(seconds).truncatedTo(ChronoUnit.MICROS)
    }
}
