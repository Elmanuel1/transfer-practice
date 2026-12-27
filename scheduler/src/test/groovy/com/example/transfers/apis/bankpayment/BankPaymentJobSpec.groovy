package com.example.transfers.apis.bankpayment

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.bankclient.clients.BankProxyClient
import com.example.bankclient.exception.BankProxyFailedException
import com.example.bankclient.models.payment.CancelledBy
import com.example.bankclient.models.payment.PaymentAnswer
import com.example.bankclient.models.returnedpayment.ReturnedPayment
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.config.ScheduledTaskHolder
import org.springframework.test.annotation.DirtiesContext
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Instant
import java.util.concurrent.TimeUnit

import static com.example.transfers.WaitingPayment.save
import static com.example.transfers.WaitingPayment.state
import static com.example.transfers.WaitingPayment.version
import static com.example.transfers.models.bank.Bank.NORTH
import static com.example.transfers.models.bank.Bank.PARTNER
import static com.example.transfers.models.currency.Currency.EUR
import static com.example.transfers.models.currency.Currency.USD
import static org.springframework.scheduling.config.TaskExecutionOutcome.Status.ERROR
import static org.springframework.scheduling.config.TaskExecutionOutcome.Status.SUCCESS

// The app, with a mock for the proxies of the banks. The timers do nothing after the start: the tests run the jobs themselves.
@DirtiesContext
@SpringBootTest(properties = ['bank-payment.every=1h', 'bank-payment.size=2', 'manual-confirm.every=1h', 'transfers.send-due-every=1h',
        'ledger.client.writer-target=static://127.0.0.1:1', 'ledger.client.reader-target=static://127.0.0.1:1'])
class BankPaymentJobSpec extends Specification {

    @SpringBean
    BankProxyClient proxies = Mock()

    @Autowired
    List<BankResultJob> resultJobs

    @Autowired
    List<BankReturnJob> returnJobs

    @Autowired
    OverduePaymentJob overdueJob

    @Autowired
    JdbcClient jdbc

    @Autowired
    MeterRegistry registry

    @Autowired
    ScheduledTaskHolder timers

    def log = new ListAppender<ILoggingEvent>()

    def setup() {
        // Each timer runs its job once at the start, and that run would take the payments of a test.
        new PollingConditions(timeout: 5, delay: 0.02).eventually {
            assert timers.scheduledTasks.every { it.task.lastExecutionOutcome.status() in [SUCCESS, ERROR] }
        }
        log.start()
        logger().addAppender(log)
    }

    def cleanup() {
        logger().detachAppender(log)
        jdbc.sql('DELETE FROM transfers').update()
    }

    def "it asks each proxy for its own payments, a page at a time, and leaves new ones to the messages"() {
        given: "with a page of 2"
        def atPartner = (1..5).collect { save(jdbc, [request: 'RESULT', minutes: 6]) }
        def atNorth = save(jdbc, [request: 'RESULT', minutes: 6, bank: 'NORTH'])
        def fresh = save(jdbc, [request: 'RESULT', minutes: 4])
        def asked = [:].withDefault { [] }

        when:
        runJobs()

        then:
        4 * proxies.find(_, _) >> { Bank bank, List<String> ids ->
            asked[bank] << ids
            ids.collectEntries { [it, new PaymentAnswer.Paid()] }
        }
        2 * proxies.findReturns(_) >> []
        0 * proxies._
        asked[PARTNER].flatten() as Set == atPartner as Set
        asked[PARTNER]*.size() == [2, 2, 1]
        asked[NORTH] == [[atNorth]]
        (atPartner + atNorth).every { state(jdbc, it)[1] == 'DELIVER' }
        state(jdbc, fresh)[1] == 'RESULT'
    }

    def "one that waits to be sent, and that its proxy does not have, gets a new message"() {
        given:
        def id = save(jdbc, [request: 'SEND_TO_BANK', minutes: 6])
        def before = version(jdbc, id)

        when:
        runJobs()

        then:
        1 * proxies.find(PARTNER, [id]) >> [(id): new PaymentAnswer.Missing()]
        proxies.findReturns(_) >> []
        0 * proxies._
        state(jdbc, id) == ['IN_PROGRESS', 'SEND_TO_BANK', null, null]
        version(jdbc, id) != before
        errors().empty
    }

    def "one that waits to be sent for more than 10 minutes is cancelled at its proxy, and #answer ends as #after"() {
        given:
        def id = save(jdbc, [request: 'SEND_TO_BANK', minutes: 11])

        when:
        runJobs()

        then:
        1 * proxies.cancel(PARTNER, id, { it == 9.20 }, EUR) >> answer
        proxies.findReturns(_) >> []
        0 * proxies._
        state(jdbc, id) == after

        where:
        answer                                            || after
        new PaymentAnswer.Cancelled(CancelledBy.TIME_LIMIT) || ['IN_PROGRESS', 'RETURN', null, 'AB03']
        new PaymentAnswer.InProgress(false)               || ['IN_PROGRESS', 'RESULT', null, null]
        new PaymentAnswer.Pending()                       || ['IN_PROGRESS', 'SEND_TO_BANK', null, null]
        new PaymentAnswer.NoAnswer('UNAVAILABLE')         || ['IN_PROGRESS', 'SEND_TO_BANK', null, null]
    }

    def "the cancellation of a customer is asked for again, whatever it waits for"() {
        given:
        def id = save(jdbc, [request: request, minutes: 11, wish: 'REQUESTED'])

        when:
        runJobs()

        then:
        (request == 'RESULT' ? 1 : 0) * proxies.find(PARTNER, [id]) >> [(id): new PaymentAnswer.InProgress(false)]
        1 * proxies.requestCancellation(PARTNER, id, { it == 9.20 }, EUR) >> new PaymentAnswer.Cancelled(CancelledBy.CUSTOMER)
        proxies.findReturns(_) >> []
        0 * proxies._
        state(jdbc, id) == ['IN_PROGRESS', 'RETURN', 'REQUESTED', null]

        where:
        request << ['SEND_TO_BANK', 'RESULT']
    }

    def "when the proxy cannot say what became of a payment it was given, a person is called and no money moves: #answer, cancelled by the customer: #wish"() {
        given:
        def id = save(jdbc, [request: 'RESULT', minutes: 6, wish: wish])
        def before = version(jdbc, id)
        proxies.find(*_) >> [(id): answer]
        proxies.findReturns(_) >> []

        when:
        runJobs()

        then:
        0 * proxies.requestCancellation(*_)
        version(jdbc, id) == before
        errors().size() == 1
        errors()[0].contains(id)

        where:
        [answer, wish] << [[new PaymentAnswer.Missing(), new PaymentAnswer.Pending(), new PaymentAnswer.Error('another amount')], [null, 'REQUESTED']].combinations()
    }

    def "a proxy that is down does not stop the other one, and no person is called"() {
        given:
        def atPartner = save(jdbc, [request: 'RESULT', minutes: 6])
        def atNorth = save(jdbc, [request: 'RESULT', minutes: 6, bank: 'NORTH'])
        proxies.find(PARTNER, _) >> { throw new BankProxyFailedException(PARTNER, new IllegalStateException('down')) }
        proxies.find(NORTH, _) >> [(atNorth): new PaymentAnswer.Paid()]
        proxies.findReturns(_) >> []

        when:
        runJobs()

        then:
        state(jdbc, atPartner)[1] == 'RESULT'
        state(jdbc, atNorth)[1] == 'DELIVER'
        errors().empty
    }

    def "an answer that cannot be saved does not stop the others"() {
        given:
        def ids = (1..2).collect { save(jdbc, [request: 'RESULT', minutes: 6]) }.sort()
        proxies.find(*_) >> [(ids[1]): new PaymentAnswer.Paid()]
        proxies.findReturns(_) >> []

        when:
        runJobs()

        then:
        ids.collect { state(jdbc, it)[1] } == ['RESULT', 'DELIVER']
        errors().size() == 1
        errors()[0].contains(ids[0])
    }

    def "those that wait too long are counted and call a person: #request after #limit minutes"() {
        given:
        save(jdbc, [request: request, minutes: limit - 1])
        save(jdbc, [request: request, minutes: limit + 1])
        proxies.find(*_) >> { Bank bank, List<String> ids -> ids.collectEntries { [it, new PaymentAnswer.InProgress(false)] } }
        proxies.cancel(*_) >> new PaymentAnswer.NoAnswer('UNAVAILABLE')
        proxies.findReturns(_) >> []

        when:
        runJobs()

        then:
        registry.get('transfer.requests.overdue').tag('request', request).gauge().value() == 1
        registry.get('transfer.requests.oldest.age').tag('request', request).timeGauge().value(TimeUnit.MINUTES) as int == limit + 1
        errors() == ["1 transfers wait for $request for longer than its limit, a person has to look".toString()]

        where:
        request        | limit
        'SEND_TO_BANK' | 10
        'RESULT'       | 30
    }

    def "money that comes back is saved once, and then confirmed: #status ends as #after"() {
        given:
        def id = save(jdbc, [status: status, request: request])

        when:
        runJobs()

        then:
        2 * proxies.findReturns(PARTNER) >>> [[returned(id)], []]
        1 * proxies.confirmReturn(PARTNER, id)
        1 * proxies.findReturns(NORTH) >> []
        0 * proxies._
        state(jdbc, id) == after
        errors().empty

        when: "the proxy did not get the confirmation"
        def saved = version(jdbc, id)
        runJobs()

        then:
        2 * proxies.findReturns(PARTNER) >>> [[returned(id)], []]
        1 * proxies.confirmReturn(PARTNER, id)
        1 * proxies.findReturns(NORTH) >> []
        version(jdbc, id) == saved
        errors().empty

        where:
        status        | request   || after
        'SETTLED'     | null      || ['SETTLED', 'RETURN', null, 'AC04']
        'IN_PROGRESS' | 'DELIVER' || ['IN_PROGRESS', 'DELIVER', null, 'AC04']
    }

    def "money that comes back waits until the result is saved"() {
        given:
        def id = save(jdbc, [request: 'RESULT'])

        when:
        runJobs()

        then:
        1 * proxies.findReturns(PARTNER) >> [returned(id)]
        1 * proxies.findReturns(NORTH) >> []
        0 * proxies._
        state(jdbc, id) == ['IN_PROGRESS', 'RESULT', null, null]
        errors().empty
    }

    def "a return of #amount #currency for a payment of 9.20 EUR moves no money, is not confirmed, and does not stop the next one"() {
        given:
        def wrong = save(jdbc, [status: 'SETTLED'])
        def right = save(jdbc, [status: 'SETTLED'])

        when:
        runJobs()

        then:
        2 * proxies.findReturns(PARTNER) >>> [[returned(wrong, amount, currency), returned(right)], [returned(wrong, amount, currency)]]
        1 * proxies.findReturns(NORTH) >> []
        1 * proxies.confirmReturn(PARTNER, right)
        0 * proxies._
        state(jdbc, wrong) == ['SETTLED', null, null, null]
        state(jdbc, right)[1] == 'RETURN'
        errors().size() == 2
        errors().every { it.contains(wrong) }

        where:
        amount | currency
        9.10   | EUR
        9.20   | USD
    }

    def "a return of another amount than the one that is saved already is not confirmed, and calls a person"() {
        given:
        def id = save(jdbc, [status: 'SETTLED'])
        proxies.findReturns(PARTNER) >>> [[returned(id)], [], [returned(id, 9.10)]]
        proxies.findReturns(NORTH) >> []
        runJobs()

        when:
        runJobs()

        then:
        0 * proxies.confirmReturn(*_)
        errors().size() == 1
        errors().first().contains(id)
    }

    def "a return through another bank than the one that got the payment, or for no transfer, is not saved"() {
        given:
        def id = save(jdbc, [status: 'SETTLED', bank: 'NORTH'])
        proxies.findReturns(PARTNER) >> [returned(id), returned('unknown')]
        proxies.findReturns(NORTH) >> []

        when:
        runJobs()

        then:
        0 * proxies.confirmReturn(*_)
        state(jdbc, id) == ['SETTLED', null, null, null]
        errors().size() == 2
    }

    private void runJobs() {
        [resultJobs, returnJobs, overdueJob].flatten()*.run()
    }

    private static ReturnedPayment returned(String id, BigDecimal amount = 9.20, Currency currency = EUR) {
        new ReturnedPayment(id, amount, currency, 'AC04', Instant.now())
    }

    private List<String> errors() {
        log.list.findAll { it.level == Level.ERROR }*.formattedMessage
    }

    private static Logger logger() {
        LoggerFactory.getLogger('com.example.transfers') as Logger
    }
}
