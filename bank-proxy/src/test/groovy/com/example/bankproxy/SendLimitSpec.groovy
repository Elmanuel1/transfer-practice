package com.example.bankproxy

import com.example.bankproxy.clients.BankClient
import com.example.bankproxy.clients.BankRequest
import com.example.bankproxy.clients.BankTranslator
import com.example.bankproxy.clients.CancellationTranslator
import com.example.bankproxy.clients.CreditTransferTranslator
import com.example.bankproxy.clients.StatusRequestTranslator
import com.example.bankproxy.clients.SavedSend
import com.example.bankproxy.config.BankProxyProperties
import com.example.bankproxy.config.PaymentLog
import com.example.bankproxy.exception.TimeLimitException
import com.example.bankproxy.models.payment.ClaimedPayment
import com.example.bankproxy.models.payment.NextCall
import com.example.bankproxy.models.payment.Payment
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.PaymentInstruction
import com.example.bankproxy.models.payment.PaymentOrder
import com.example.bankproxy.models.payment.SendCount
import com.example.bankproxy.models.payment.BankReply
import com.example.transfers.config.Metrics
import com.example.transfers.database.Committed
import com.example.transfers.models.currency.Currency
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.time.Instant

// A call to the bank is over before another instance may take the payment.
class SendLimitSpec extends Specification {

    def "a saved send is used once, and only while it is valid"() {
        given:
        def send = savedBefore(Duration.ofSeconds(age))

        expect:
        send.use(Duration.ofSeconds(30)).present == usable
        !send.use(Duration.ofSeconds(30)).present

        where:
        age | usable
        0   | true
        29  | true
        31  | false
    }

    def "a send that is not made, because it was saved too long ago, says nothing about the bank, and is not counted"() {
        given:
        def registry = new SimpleMeterRegistry()
        def metrics = new Metrics(registry)
        def bankClient = new BankClient(bankThatGets(Stub(CreditTransferTranslator)), settings(60, 180), new PaymentLog(metrics), metrics)

        when: "as many as the breaker looks at"
        def replies = (1..20).collect { bankClient.send(savedBefore(Duration.ofSeconds(31))) }

        then:
        replies.every { it instanceof BankReply.NoAnswer }
        !bankClient.down
        registry.find('bank.calls').timer() == null
        registry.get('bank.sends').counters().every { it.count() == 0 }
    }

    def "sends that are not made while the bank is tested leave the test calls to others"() {
        given: "a bank that nobody can reach"
        def translator = Stub(CreditTransferTranslator) {
            toRequest(_, _) >> new BankRequest('POST', '/', [:], '')
        }
        def metrics = new Metrics(new SimpleMeterRegistry())
        def bankClient = new BankClient(bankThatGets(translator), settings(60, 180, Duration.ofMillis(200)), new PaymentLog(metrics), metrics)
        def take = { !bankClient.takeWork(1) { ['payment'] }.empty }
        20.times { bankClient.send(savedBefore(Duration.ZERO)) }

        expect:
        bankClient.down

        and: "the breaker lets test calls through again"
        new PollingConditions(timeout: 5).eventually { assert take() }

        when: "more than the 3 test calls"
        def taken = (1..10).collect {
            bankClient.send(savedBefore(Duration.ofSeconds(31)))
            take()
        }

        then:
        taken.every()
    }

    def "a bank that is tested gets no more than the test calls, and a call that is not needed is left to others"() {
        given: "a bank that nobody can reach"
        def translator = Stub(CreditTransferTranslator) {
            toRequest(_, _) >> new BankRequest('POST', '/', [:], '')
        }
        def metrics = new Metrics(new SimpleMeterRegistry())
        def bankClient = new BankClient(bankThatGets(translator), settings(60, 180, Duration.ofMillis(200)), new PaymentLog(metrics), metrics)
        20.times { bankClient.send(savedBefore(Duration.ZERO)) }
        def picked = []

        when: "the look for payments finds none, and the look for follow-up requests is made at the same moment"
        new PollingConditions(timeout: 5).eventually { assert requestsFoundWhileNoPaymentIsDue(bankClient) == ['request'] }

        and: "many payments are due"
        def looks = (1..3).collect { bankClient.takeWork(50) { limit -> picked << limit; (1..limit).toList() }.size() }

        then: "each look has one test call, until all 3 are taken"
        picked == [1, 1]
        looks == [1, 1, 0]
    }

    def "a look for work that began before the bank was down allows no further test calls"() {
        given: "a bank that nobody can reach"
        def translator = Stub(CreditTransferTranslator) {
            toRequest(_, _) >> new BankRequest('POST', '/', [:], '')
        }
        def metrics = new Metrics(new SimpleMeterRegistry())
        def bankClient = new BankClient(bankThatGets(translator), settings(60, 180, Duration.ofMillis(200)), new PaymentLog(metrics), metrics)
        def take = { bankClient.takeWork(1) { ['payment'] }.size() }

        when: "it finds nothing, and ends after the first of the 3 test calls"
        bankClient.takeWork(50) {
            20.times { bankClient.send(savedBefore(Duration.ZERO)) }
            new PollingConditions(timeout: 5).eventually { assert take() == 1 }
            []
        }

        then:
        (1..10).sum { take() } == 2
    }

    def "the settings are #what when a call can take 42 seconds, a claim #claim and 'not found' counts after #trusted"() {
        when:
        def refused = null
        def policy = null
        try {
            policy = settings(claim, trusted).retryPolicy()
        } catch (TimeLimitException wrong) {
            refused = wrong
        }

        then:
        (refused != null) == (what == 'refused')
        refused || policy.notFoundCountsAfter() == Duration.ofSeconds(42 + trusted)

        where:
        claim | trusted | what
        60    | 180     | 'accepted'
        43    | 44      | 'accepted'
        42    | 180     | 'refused'
        60    | 60      | 'refused'
        200   | 180     | 'refused'
    }

    private static List<String> requestsFoundWhileNoPaymentIsDue(BankClient bankClient) {
        def requests = []
        bankClient.takeWork(50) {
            requests.addAll(bankClient.takeWork(50) { ['request'] })
            []
        }
        requests
    }

    private static SavedSend savedBefore(Duration age) {
        def now = Instant.now()
        // Only the payment itself matters here, and not what is in it.
        def order = new PaymentOrder(new PaymentId('1'), 10.50, Currency.USD, new PaymentInstruction(null, null, null))
        def claimed = new ClaimedPayment(new Payment.InProgress(order, new SendCount(1, now, now), null, new NextCall(NextCall.Kind.FIND_STATUS, now)), now, now)
        new SavedSend(new Committed(claimed, System.nanoTime() - age.toNanos()))
    }

    private static BankProxyProperties settings(int claim, int trusted, Duration openFor = Duration.ofSeconds(15)) {
        def seconds = { Duration.ofSeconds(it) }
        new BankProxyProperties('PARTNER', URI.create('http://127.0.0.1:1'), seconds(2), seconds(10), seconds(30), seconds(claim), seconds(1), 200, 50, 3,
                seconds(trusted), seconds(300), [seconds(1800)], true, seconds(10), seconds(180), seconds(300), seconds(60), seconds(300),
                new BankProxyProperties.Breaker(20, 50, 3, openFor))
    }

    private BankTranslator bankThatGets(CreditTransferTranslator transfers) {
        new BankTranslator(transfers, Stub(StatusRequestTranslator), Stub(CancellationTranslator))
    }
}
