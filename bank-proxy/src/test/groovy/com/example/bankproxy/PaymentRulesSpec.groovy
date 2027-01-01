package com.example.bankproxy

import com.example.bankproxy.models.payment.BankCancellationStatus
import com.example.bankproxy.models.payment.BankReply
import com.example.bankproxy.models.payment.CancellationReply
import com.example.bankproxy.models.payment.CancelledBy
import com.example.bankproxy.models.payment.ClaimedPayment
import com.example.bankproxy.models.payment.ClaimedSend
import com.example.bankproxy.models.payment.Decision
import com.example.bankproxy.models.payment.NextCall
import com.example.bankproxy.models.payment.Payment
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.PaymentOrder
import com.example.bankproxy.models.payment.RetryPolicy
import com.example.bankproxy.models.payment.SendCount
import com.example.bankproxy.models.payment.SendReply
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

    def "asked #asked seconds after send #sends, #reply leads to #next"() {
        given:
        def payment = payment()
        (sends - 1).times { payment = sentAgain(payment, 180 * (it + 1)) }
        def askedAt = 180 * (sends - 1) + asked

        when:
        def decision = payment.decide(check(payment, askedAt, reply), at(askedAt), POLICY)

        then:
        (decision instanceof Decision.RecordResult ? 'a result' : decision.payment().nextCall().kind().name()) == next

        where:
        sends | asked | reply                          || next
        1     | 179   | new StatusReply.NotFound()     || 'FIND_STATUS'
        1     | 180   | new StatusReply.NotFound()     || 'SEND'
        2     | 179   | new StatusReply.NotFound()     || 'FIND_STATUS'
        2     | 180   | new StatusReply.NotFound()     || 'SEND'
        3     | 179   | new StatusReply.NotFound()     || 'FIND_STATUS'
        3     | 180   | new StatusReply.NotFound()     || 'REQUEST_CANCELLATION'
        1     | 0     | new StatusReply.Failed('AC04') || 'a result'
        2     | 179   | new StatusReply.Failed('AC04') || 'FIND_STATUS'
        2     | 180   | new StatusReply.Failed('AC04') || 'a result'
        3     | 0     | new StatusReply.Paid()         || 'a result'
        3     | 9999  | new StatusReply.InProgress()   || 'FIND_STATUS'
        3     | 9999  | new BankReply.NoAnswer()       || 'FIND_STATUS'
    }

    def "a repeat that is due does not go out once the bank reports #reply"() {
        given:
        def due = payment().decide(check(payment(), 180, new StatusReply.NotFound()), at(180), POLICY).payment()

        expect:
        due.nextCall() == NextCall.send(at(180))
        due.decide((SendReply) reply, at(181)).payment().nextCall() == NextCall.findStatus(at(181))

        where:
        reply << [new SendReply.InProgress(), new SendReply.Failed('AC04'), new BankReply.UnknownCode('WHAT')]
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

    def "a person is told when the limit passes after the status request that led to a repeat, and before the repeat"() {
        given: "a repeat that waited until 5 seconds after the limit"
        def now = at(HALF_AN_HOUR + 5)
        def count = new SendCount(2, SENT, now)
        def payment = new Payment.InProgress(payment().order(), count, null, NextCall.findStatus(POLICY.notFoundCountsFrom(count)))

        expect: "told when it is sent, unless the answer before came after the limit"
        new ClaimedSend(new ClaimedPayment(payment, now, now.plusSeconds(60)), at(HALF_AN_HOUR + answered)).saved(POLICY).overdueSince() == told

        and: "not again with the next answer"
        !payment.isOverdue(at(HALF_AN_HOUR + 200), POLICY)

        where:
        answered || told
        -5       || SENT
        1        || null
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

    /** The bank does not have it, and the repeat goes out in the same second. */
    private static Payment.InProgress sentAgain(Payment.InProgress payment, int askedAt) {
        def due = payment.decide(check(payment, askedAt, new StatusReply.NotFound()), at(askedAt), POLICY).payment()
        assert due.nextCall() == NextCall.send(at(askedAt))
        def count = new SendCount(due.count().sends() + 1, due.count().firstAt(), at(askedAt))
        new Payment.InProgress(due.order(), count, due.cancellation(), NextCall.findStatus(POLICY.notFoundCountsFrom(count)))
    }

    private static StatusCheck check(Payment.InProgress payment, int askedAt, StatusReply reply) {
        StatusCheck.of(new ClaimedPayment(payment, at(askedAt), at(askedAt + 60)), reply, POLICY)
    }

    private static Instant at(int seconds) {
        SENT.plusSeconds(seconds)
    }
}
