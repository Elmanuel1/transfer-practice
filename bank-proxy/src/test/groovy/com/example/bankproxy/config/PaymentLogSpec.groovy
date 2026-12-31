package com.example.bankproxy.config

import com.example.bankproxy.models.payment.CancelledBy
import com.example.bankproxy.models.payment.Decision
import com.example.bankproxy.models.payment.NextCall
import com.example.bankproxy.models.payment.Payment
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.PaymentOrder
import com.example.bankproxy.models.payment.RetryPolicy
import com.example.bankproxy.models.payment.SavedDecision
import com.example.bankproxy.models.payment.SendCount
import com.example.transfers.config.Metrics
import com.example.transfers.models.currency.Currency
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

class PaymentLogSpec extends Specification {

    static final Instant SENT = Instant.parse('2026-05-04T10:00:00Z')
    static final RetryPolicy POLICY = new RetryPolicy(
            3, Duration.ofMinutes(3), Duration.ofMinutes(5), [Duration.ofMinutes(30)], true, Duration.ofSeconds(10), Duration.ofMinutes(3))

    def registry = new SimpleMeterRegistry()
    def paymentLog = new PaymentLog(new Metrics(registry))
    def id = new PaymentId('1')

    def "every counter is there with zero from the start"() {
        expect:
        registry.meters.countBy { it.id.name } ==
                ['bank.payments.overdue': 1, 'bank.answers.rejected': 1, 'bank.payments.results': 6, 'bank.sends': 3]
        registry.meters.every { it.count() == 0 }
    }

    def "a payment that passes a limit counts once"() {
        when: "answers come 26, 31 and 36 minutes after the send"
        [26, 31, 36].each { minutes ->
            def asked = new NextCall(NextCall.Kind.FIND_STATUS, SENT.plus(Duration.ofMinutes(minutes)))
            def payment = new Payment.InProgress(order(), new SendCount(1, SENT, SENT), null, asked)
            def overdueSince = payment.isOverdue(asked.at(), POLICY) ? payment.openSince() : null
            paymentLog.log(new SavedDecision(id, new Decision.KeepOpen(payment), overdueSince))
        }

        then:
        registry.get('bank.payments.overdue').counter().count() == 1
    }

    def "an answer that does not fit the payment counts"() {
        when:
        paymentLog.log(new SavedDecision(id, new Decision.ManualReview('is PAID, and the bank says RJCT')))

        then:
        registry.get('bank.answers.rejected').counter().count() == 1
    }

    def "a result counts with who cancelled the payment"() {
        when:
        paymentLog.log(new SavedDecision(id, new Decision.RecordResult(new Payment.Cancelled(order(), CancelledBy.CUSTOMER, null))))

        then:
        registry.get('bank.payments.results').tags('status', 'CANCELLED', 'cancelled_by', 'CUSTOMER').counter().count() == 1
    }

    private PaymentOrder order() {
        new PaymentOrder(id, 1.00, Currency.USD, null)
    }
}
