package com.example.bankproxy

import com.example.bankproxy.models.payment.BankCancellationStatus
import com.example.bankproxy.models.payment.BankReply
import com.example.bankproxy.models.payment.CancellationReply
import com.example.bankproxy.models.payment.CancelledBy
import com.example.bankproxy.models.payment.ClaimedPayment
import com.example.bankproxy.models.payment.Decision
import com.example.bankproxy.models.payment.NextCall
import com.example.bankproxy.models.payment.Payment
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.PaymentOrder
import com.example.bankproxy.models.payment.RetryPolicy
import com.example.bankproxy.models.payment.SendCount
import com.example.bankproxy.models.payment.StatusCheck
import com.example.bankproxy.models.payment.StatusReply
import com.example.transfers.models.currency.Currency
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

// What follows from an answer of the bank, without a bank and a database. All times are in seconds after the first send.
class PaymentRulesSpec extends Specification {

    static final Instant SENT = Instant.parse('2026-05-01T10:00:00Z')
    static final RetryPolicy POLICY = policy(180, 300)
    static final int HALF_AN_HOUR = 1800
    static final int TWELVE_HOURS = 43_200

    def "asked #asked seconds after send #sends, #reply leads to #decision"() {
        given:
        def payment = payment()
        (sends - 1).times { payment = payment.decide(check(payment, 180 * (it + 1), new StatusReply.NotFound()), at(180 * (it + 1)), POLICY).payment() }
        def askedAt = 180 * (sends - 1) + asked

        expect:
        payment.count().sends() == sends
        payment.decide(check(payment, askedAt, reply), at(askedAt), POLICY).class == decision

        where:
        sends | asked | reply                          || decision
        1     | 179   | new StatusReply.NotFound()     || Decision.KeepOpen
        1     | 180   | new StatusReply.NotFound()     || Decision.SendAgain
        2     | 179   | new StatusReply.NotFound()     || Decision.KeepOpen
        2     | 180   | new StatusReply.NotFound()     || Decision.SendAgain
        3     | 180   | new StatusReply.NotFound()     || Decision.KeepOpen
        1     | 0     | new StatusReply.Failed('AC04') || Decision.RecordResult
        2     | 179   | new StatusReply.Failed('AC04') || Decision.KeepOpen
        2     | 180   | new StatusReply.Failed('AC04') || Decision.RecordResult
        3     | 0     | new StatusReply.Paid()         || Decision.RecordResult
        3     | 9999  | new StatusReply.InProgress()   || Decision.KeepOpen
        3     | 9999  | new BankReply.NoAnswer()       || Decision.KeepOpen
    }

    def "a person is told of each limit, when a call takes #call s, a check comes #late s late, and 'not found' counts after #trusted s"() {
        given:
        def policy = policy(trusted, 300)
        def payment = payment(policy)
        def told = []

        when: "the bank never answers"
        for (int now = trusted + late; now < 50_000;) {
            def asked = new ClaimedPayment(payment, at(now), at(now + 60))
            def saved = at(now + call)
            if (payment.isOverdue(saved, policy)) {
                told << now + call
            }
            payment = payment.decide(StatusCheck.of(asked, new BankReply.NoAnswer(), policy), saved, policy).payment()
            now = Duration.between(SENT, payment.nextCall().at()).toSeconds() + late
        }

        then: "at the first answer after each limit, and at most once more"
        [HALF_AN_HOUR, TWELVE_HOURS].every { limit -> told.any { it >= limit && it <= limit + 300 + late + call } }
        told.size() <= 4
        told.every { it >= HALF_AN_HOUR }

        where:
        call | late | trusted
        0    | 0    | 180
        10   | 0    | 180
        10   | 60   | 180
        12   | 1    | 180
        10   | 60   | 720
        10   | 7    | 1790
    }

    def "a person is told when the limit passes during the status request that leads to another send"() {
        given: "asked 5 seconds before the limit, and answered 5 seconds after it"
        def policy = policy(HALF_AN_HOUR - 5, 300)
        def payment = payment(policy)

        expect:
        payment.isOverdue(at(HALF_AN_HOUR + 5), policy)
    }

    def "an answer '#second' after '#first' to the same cancellation request #what"() {
        given:
        def cancelled = payment().requestCancellation(CancelledBy.CUSTOMER, at(10), POLICY)
        def message = cancelled.cancellation().state().message()
        def answered = cancelled.decide(reply(first), at(11)).payment()

        expect:
        (reply(second).contradiction(answered.cancellation(), message) != null) == disagrees

        where:
        first       | second      || disagrees
        'CNCL'      | 'RJCR LEGL' || true
        'RJCR NOOR' | 'RJCR LEGL' || true
        'RJCR LEGL' | 'RJCR NOOR' || true
        'RJCR LEGL' | 'RJCR LEGL' || false
        'PDCR'      | 'CNCL'      || false
        'CNCL'      | 'PDCR'      || false
        what = disagrees ? 'disagrees' : 'is no contradiction'
    }

    private static CancellationReply reply(String text) {
        def (code, reason) = [*text.split(' '), null]
        CancellationReply.of(BankCancellationStatus.Code.valueOf(code), reason)
    }

    private static RetryPolicy policy(int trusted, int statusEvery) {
        new RetryPolicy(3, Duration.ofSeconds(trusted), Duration.ofSeconds(statusEvery),
                [HALF_AN_HOUR, TWELVE_HOURS].collect { Duration.ofSeconds(it) }, true, Duration.ofSeconds(10), Duration.ofSeconds(180))
    }

    private static Payment.InProgress payment(RetryPolicy policy = POLICY) {
        def count = new SendCount(1, SENT, SENT)
        def order = new PaymentOrder(new PaymentId('1'), 10.50, Currency.USD, null)
        new Payment.InProgress(order, count, null, NextCall.findStatus(policy.notFoundCountsFrom(count)))
    }

    private static StatusCheck check(Payment.InProgress payment, int askedAt, StatusReply reply) {
        StatusCheck.of(new ClaimedPayment(payment, at(askedAt), at(askedAt + 60)), reply, POLICY)
    }

    private static Instant at(int seconds) {
        SENT.plusSeconds(seconds)
    }
}
