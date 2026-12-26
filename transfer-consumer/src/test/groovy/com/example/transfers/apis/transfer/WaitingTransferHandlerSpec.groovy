package com.example.transfers.apis.transfer

import com.example.transfers.Samples
import com.example.transfers.config.RequestHandler
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.exception.RequestTooRecentException
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.CompletedTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.accountbalance.AccountBalanceService
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.function.Consumer

// The whole app without Kafka: the tests of the module retries show how a message gets to the handler.
@SpringBootTest(properties = ['spring.kafka.admin.auto-create=false', 'spring.kafka.listener.auto-startup=false'])
class WaitingTransferHandlerSpec extends Specification {

    static final Counterparty BEN = new Counterparty.OurAccount('acc_2')

    @Autowired
    RequestHandler handler

    @Autowired
    TransferService transfers

    @Autowired
    TransferRepository repository

    @Autowired
    QuoteService quotes

    @Autowired
    AccountBalanceService balances

    @Autowired
    Database database

    @Autowired
    MeterRegistry registry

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

    def "two instances with the same message carry it out once"() {
        given:
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.Pending(transferId, quote, quote.price()), ago(6)) }
        def before = usd('acc_1')
        def together = new CyclicBarrier(2)
        def instances = Executors.newFixedThreadPool(2)

        when:
        (1..2).collect { instances.submit { together.await(); handler.handle(id) } }*.get()

        then:
        transfers.find(id) instanceof BankTransfer.Pending
        usd('acc_1') == [before[0], before[1] - 10.1]

        cleanup:
        instances?.shutdownNow()
    }

    def "a first request of #age seconds is left to the call that made it"() {
        given:
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.Pending(transferId, quote, quote.price()), ago(age)) }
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

    def "a later request is carried out at once, and reports how long it waited"() {
        given:
        def id = sent()
        def held = usd('acc_1')
        update(id) { pending -> new WaitingTransfer.Deliver(pending, ago(0)) }
        def reported = delivered()

        when:
        handler.handle(id)

        then:
        transfers.find(id) instanceof BankTransfer.Settled
        usd('acc_1') == [held[0] - 10.1, held[1]]
        delivered() == reported + 1
    }

    def "a return that arrives while the payment is carried out is kept, and follows"() {
        given: "a bank event that has the row, and a handler that has read it before"
        def id = sent()
        def held = usd('acc_1')
        update(id) { pending -> new WaitingTransfer.Deliver(pending, ago(6)) }
        def hasLock = new CountDownLatch(1)
        def instances = Executors.newFixedThreadPool(2)

        when:
        def event = instances.submit {
            inTransaction { tx ->
                def waiting = transfers.findForUpdate(tx, id)
                hasLock.countDown()
                sleep(500)
                repository.update(tx, waiting.apply(BankEventType.RETURNED, 'AC04').transfer())
            }
        }
        hasLock.await()
        handler.handle(id)
        event.get()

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
        def id = waiting { transferId, quote -> new FirstRequest.Send(new BankTransfer.Pending(transferId, quote, quote.price()), ago(6)) }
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
        balances.findAll(account).find { it.currency() == Currency.USD }.with { [it.posted(), it.available()] }
    }

    private long delivered() {
        registry.find('transfer.requests.duration').tags('request', 'DELIVER', 'first', 'false').timer()?.count() ?: 0
    }

    private static Instant ago(int seconds) {
        Instant.now().minusSeconds(seconds).truncatedTo(ChronoUnit.MICROS)
    }
}
