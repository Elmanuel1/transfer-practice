package com.example.bankproxy

import com.example.bankproxy.clients.SavedSend
import com.example.bankproxy.config.BankProxyProperties
import com.example.bankproxy.exception.TimeLimitException
import com.example.bankproxy.models.payment.ClaimedPayment
import com.example.bankproxy.models.payment.NextCall
import com.example.bankproxy.models.payment.Payment
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.PaymentInstruction
import com.example.bankproxy.models.payment.PaymentOrder
import com.example.bankproxy.models.payment.SendCount
import com.example.transfers.database.Committed
import com.example.transfers.models.currency.Currency
import spock.lang.Specification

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
        refused || policy.trustedAfter() == Duration.ofSeconds(42 + trusted)

        where:
        claim | trusted | what
        60    | 180     | 'accepted'
        43    | 44      | 'accepted'
        42    | 180     | 'refused'
        60    | 60      | 'refused'
        200   | 180     | 'refused'
    }

    private static SavedSend savedBefore(Duration age) {
        def now = Instant.now()
        // Only the payment itself matters here, and not what is in it.
        def order = new PaymentOrder(new PaymentId('1'), 10.50, Currency.USD, new PaymentInstruction(null, null, null))
        def claimed = new ClaimedPayment(new Payment.InProgress(order, new SendCount(1, now, now), null, new NextCall(NextCall.Kind.FIND_STATUS, now)), now, now)
        new SavedSend(new Committed(claimed, System.nanoTime() - age.toNanos()))
    }

    private static BankProxyProperties settings(int claim, int trusted) {
        def seconds = { Duration.ofSeconds(it) }
        new BankProxyProperties(URI.create('http://bank'), seconds(2), seconds(10), seconds(30), seconds(claim), seconds(1), 200, 3,
                seconds(trusted), seconds(300), [seconds(1800)], true, seconds(10), seconds(180), seconds(300), seconds(300),
                new BankProxyProperties.Breaker(20, 50, 3, seconds(15)))
    }
}
