package com.example.bankproxy.config

import com.example.bankproxy.models.payment.CancelledBy
import com.example.bankproxy.models.payment.Decision
import com.example.bankproxy.models.payment.NextCall
import com.example.bankproxy.models.payment.Payment
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.PaymentOrder
import com.example.bankproxy.models.payment.SavedDecision
import com.example.bankproxy.models.payment.SendCount
import com.example.transfers.config.Metrics
import com.example.transfers.models.currency.Currency
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.time.Instant

class PaymentLogSpec extends Specification {

    static final Instant SENT = Instant.parse('2026-05-04T10:00:00Z')

    def registry = new SimpleMeterRegistry()
    def paymentLog = new PaymentLog(new Metrics(registry))
    def id = new PaymentId('1')

    def "every counter is there with zero from the start"() {
        expect:
        registry.meters.countBy { it.id.name } ==
                ['bank.payments.overdue': 1, 'bank.answers.rejected': 1, 'bank.payments.results': 6, 'bank.sends': 3]
        registry.meters.every { it.count() == 0 }
        registry.find('bank.payments.results').counters().collect { it.id.getTag('status') }.toSet() == ['PAID', 'FAILED', 'CANCELLED'].toSet()
    }

    def "a payment that passes a limit counts once"() {
        given:
        def payment = new Payment.InProgress(order(), new SendCount(1, SENT, SENT), null, NextCall.findStatus(SENT))

        when: "only the second of three answers passes a limit"
        [null, SENT, null].each { paymentLog.log(new SavedDecision(id, new Decision.KeepOpen(payment), it)) }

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
