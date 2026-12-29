package com.example.fictionalbankproxy

import com.example.bank.generated.CancelRequest
import com.example.bank.generated.CancellationStatus
import com.example.bank.generated.CancelledBy
import com.example.bank.generated.Money
import com.example.bank.generated.Payment
import com.example.bank.generated.PaymentStatus
import com.example.bank.generated.RequestCancellationRequest
import com.example.bankproxy.BankDatabase
import com.example.fictionalbank.FictionalBank
import com.sun.net.httpserver.HttpExchange
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

import static com.example.fictionalbank.FictionalBank.after
import static com.example.fictionalbank.FictionalBank.cutsTheConnection
import static com.example.fictionalbank.FictionalBank.notFound
import static com.example.fictionalbank.FictionalBank.says
import static com.example.fictionalbank.FictionalBank.takes

class CancelSpec extends FictionalBankSpecification {

    @Shared
    @AutoCleanup
    ProxyApp app = new ProxyApp(bank.url())

    def "a payment that the proxy #has is cancelled by #who once the bank does not have it, and never sent when it comes later"() {
        given:
        if (has == 'has not sent') {
            saveUnsent()
        }

        when:
        def answer = this."$call"()

        then:
        answer.status == PaymentStatus.PAYMENT_STATUS_PENDING
        answer.cancellation == CancellationStatus.CANCELLATION_STATUS_PENDING
        settled(0, 1)
        row().subMap('status', 'cancelled_by', 'next_call') == [status: 'CANCELLED', cancelled_by: who, next_call: null]
        request().subMap('status', 'requested_by', 'messages') == [status: 'ACCEPTED', requested_by: who, messages: 0]

        when: "the payment comes after all"
        def late = app.calls.send(payment(id)).payment
        anotherIsSent()

        then:
        late.status == PaymentStatus.PAYMENT_STATUS_CANCELLED
        late.cancelledBy == CancelledBy.valueOf("CANCELLED_BY_$who")
        late.cancellation == CancellationStatus.CANCELLATION_STATUS_ACCEPTED
        settled(0, 1)
        bank.cancellations(id).empty

        where:
        has             | call                  | who
        'has not sent'  | 'cancel'              | 'TIME_LIMIT'
        'has not sent'  | 'requestCancellation' | 'CUSTOMER'
        'does not know' | 'cancel'              | 'TIME_LIMIT'
        'does not know' | 'requestCancellation' | 'CUSTOMER'
    }

    def "while the bank does not answer, an unsent payment stays open and is asked for every 10 seconds, then every 5 minutes"() {
        given:
        bank.onStatus(id, noAnswer(), noAnswer())

        when:
        requestCancellation()

        then:
        settled(0, 1)
        row().status == 'PENDING'
        nextCallIsIn(5_000, 10_000)

        when:
        timePasses('3 minutes')

        then:
        settled(0, 2)
        row().status == 'PENDING'
        nextCallIsIn(290_000, 300_000)

        when:
        timePasses('5 minutes')

        then:
        settled(0, 3)
        row().status == 'CANCELLED'
    }

    def "a person is told 30 minutes after a cancellation that the bank does not answer"() {
        given:
        bank.onStatus(id, *([noAnswer()] * 3))
        requestCancellation()
        settled(0, 1)

        when:
        timePasses('26 minutes')
        settled(0, 2)

        then:
        errors().empty

        when:
        timePasses('5 minutes')
        settled(0, 3)

        then:
        errors().size() == 1
        errors().first().startsWith("Payment $id has no result since ")
    }

    def "when the bank has a payment that was never sent, a person is told, and no money goes back"() {
        given:
        bank.payments[id] = [paymentId: id, status: 'PDNG']
        bank.onStatus(id, says(200, [status: 'PDNG']), says(200, [status: 'PDNG']))

        when:
        cancel()

        then: "our own request is gone, because the bank never got it"
        settled(0, 2)
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 3]
        requests().empty
        errors() == ["Payment $id is at the bank, and was never sent".toString()]

        when: "the customer cancels it now"
        requestCancellation()

        then: "the bank gets the request, but 'failed' does not count yet"
        settled(0, 3)
        bank.cancellations(id).size() == 1
        row().status == 'IN_PROGRESS'

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(0, 4)
        row().subMap('status', 'cancelled_by') == [status: 'CANCELLED', cancelled_by: 'CUSTOMER']
    }

    def "a customer's request goes on to the bank when that has a payment that was never sent"() {
        given:
        bank.payments[id] = [paymentId: id, status: 'PDNG']

        when:
        requestCancellation()

        then:
        settled(0, 2)
        bank.cancellations(id)*.body.reasonCode == ['CUST']
        errors().size() == 1

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(0, 3)
        row().subMap('status', 'cancelled_by') == [status: 'CANCELLED', cancelled_by: 'CUSTOMER']
    }

    def "a sent payment is cancelled when the bank accepts, and its status says so too"() {
        given:
        inProgress()

        when:
        def answer = requestCancellation()

        then:
        answer.status == PaymentStatus.PAYMENT_STATUS_IN_PROGRESS
        answer.cancellation == CancellationStatus.CANCELLATION_STATUS_PENDING
        settled(1, 1)
        row().subMap('status', 'cancelled_by', 'reason_code') == [status: 'CANCELLED', cancelled_by: 'CUSTOMER', reason_code: null]
        request().subMap('status', 'answer', 'messages') == [status: 'ACCEPTED', answer: 'CNCL', messages: 1]
        bank.cancellations(id)*.body == [[cancellationRequestId: request().message_id, paymentId: id, amount: '10.50', currency: 'USD', reasonCode: 'CUST']]
    }

    def "when the answer to a request got lost, and the payment failed because of #reason, it is #status"() {
        given:
        inProgress()
        bank.onCancellation(id, cutsTheConnection(false))
        bank.payments[id] = [paymentId: id, status: 'RJCT', reasonCode: reason]

        when:
        requestCancellation()

        then:
        settled(1, 1)
        row().subMap('status', 'cancelled_by', 'reason_code') == [status: status, cancelled_by: cancelledBy, reason_code: saved]
        request().subMap('status', 'answer') == [status: cancellation, answer: null]

        where:
        reason | status      | cancelledBy | saved  | cancellation
        'CUST' | 'CANCELLED' | 'CUSTOMER'  | null   | 'ACCEPTED'
        'AC04' | 'NOT_PAID'  | null        | 'AC04' | 'REJECTED'
        null   | 'NOT_PAID'  | null        | null   | 'REJECTED'
    }

    def "after an accepted cancellation, #status does not give the money back yet"() {
        given:
        inProgress()
        bank.onCancellation(id, says(200, [status: 'CNCL']))
        bank.onStatus(id, answer)

        when:
        requestCancellation()

        then:
        settled(1, 1)
        row().status == 'IN_PROGRESS'
        nextCallIsIn(5_000, 10_000)

        where:
        status        | answer
        'in progress' | says(200, [status: 'PDNG'])
        'no answer'   | noAnswer()
        'not found'   | notFound()
    }

    def "a payment that was paid all the same is paid, and the request is refused"() {
        given:
        inProgress()
        bank.onCancellation(id, says(200, [status: bankSays]))
        bank.payments[id] = [paymentId: id, status: status, reasonCode: reason]

        when:
        requestCancellation()

        then:
        settled(1, 1)
        row().subMap('status', 'reason_code') == [status: saved, reason_code: reason]
        request().status == 'REJECTED'

        where:
        bankSays | status | reason | saved
        'CNCL'   | 'ACSC' | null   | 'PAID'
        'PDCR'   | 'ACSC' | null   | 'PAID'
        'PDCR'   | 'RJCT' | 'AC04' | 'NOT_PAID'
    }

    def "without an answer, the same request goes to the bank again after 5 minutes"() {
        given:
        inProgress()
        bank.onCancellation(id, cutsTheConnection(false))
        bank.onStatus(id, *([says(200, [status: 'PDNG'])] * 2))

        when:
        requestCancellation()

        then:
        settled(1, 1)
        nextCallIsIn(5_000, 10_000)

        when:
        timePasses('4 minutes')

        then: "only the status until then"
        settled(1, 2)
        bank.cancellations(id).size() == 1
        nextCallIsIn(50_000, 60_000)

        when:
        timePasses('1 minute')

        then:
        settled(1, 3)
        bank.cancellations(id)*.body*.cancellationRequestId == [request().message_id] * 2
        row().status == 'CANCELLED'
    }

    def "a request that the bank has not decided is not sent again"() {
        given:
        inProgress()
        bank.onCancellation(id, says(200, [status: 'PDCR']))
        requestCancellation()
        settled(1, 1)

        when:
        timePasses('6 minutes')

        then:
        settled(1, 2)
        bank.cancellations(id).size() == 1
        row().status == 'IN_PROGRESS'
        request().subMap('status', 'answer') == [status: 'PENDING', answer: 'PDCR']
        nextCallIsIn(290_000, 300_000)
    }

    def "when the bank never had the payment, it is cancelled once that is sure, and not sent again"() {
        given:
        bank.onSend(id, cutsTheConnection(false))
        app.calls.send(payment(id))
        settled(1, 0)

        when:
        requestCancellation()

        then: "too early to be sure"
        settled(1, 1)
        row().status == 'IN_PROGRESS'
        request().subMap('status', 'answer', 'answer_reason_code') == [status: 'PENDING', answer: 'RJCR', answer_reason_code: 'NOOR']

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(1, 2)
        row().subMap('status', 'cancelled_by', 'sends') == [status: 'CANCELLED', cancelled_by: 'CUSTOMER', sends: 1]
    }

    def "when the payment arrives after the bank said that it never had it, the bank gets one new request, and no third"() {
        given:
        bank.onSend(id, cutsTheConnection(false))
        app.calls.send(payment(id))
        settled(1, 0)
        bank.onCancellation(id, *([says(200, [status: 'RJCR', reasonCode: 'NOOR'])] * 2))
        requestCancellation()
        settled(1, 1)
        def first = request().message_id

        when:
        bank.payments[id] = [paymentId: id, status: 'PDNG']
        timePasses('10 seconds')

        then:
        settled(1, 3)
        bank.cancellations(id)*.body*.cancellationRequestId == [first, request().message_id]
        request().subMap('status', 'messages') == [status: 'REJECTED', messages: 2]
        request().message_id != first
        row().status == 'IN_PROGRESS'

        when:
        timePasses('10 minutes')

        then:
        settled(1, 4)
        bank.cancellations(id).size() == 2
    }

    def "when the bank said that it never had the payment, and then that it failed because of #reason, it is #status"() {
        given:
        bank.onSend(id, cutsTheConnection(false))
        app.calls.send(payment(id))
        settled(1, 0)
        requestCancellation()
        settled(1, 1)
        assert request().answer_reason_code == 'NOOR'

        when:
        bank.payments[id] = [paymentId: id, status: 'RJCT', reasonCode: reason]
        timePasses('10 seconds')

        then:
        settled(1, 2)
        row().subMap('status', 'cancelled_by', 'reason_code') == [status: status, cancelled_by: cancelledBy, reason_code: saved]
        request().status == cancellation
        bank.cancellations(id).size() == 1

        where:
        reason | status      | cancelledBy | saved  | cancellation
        'CUST' | 'CANCELLED' | 'CUSTOMER'  | null   | 'ACCEPTED'
        'AC04' | 'NOT_PAID'  | null        | 'AC04' | 'REJECTED'
    }

    def "after the bank refused, a payment that it does not have is sent again"() {
        given:
        inProgress()
        bank.onCancellation(id, says(200, [status: 'RJCR', reasonCode: 'LEGL']))

        when:
        def answer = { app.calls.requestCancellation(cancellation()).payment }
        answer()

        then:
        settled(1, 1)
        request().subMap('status', 'answer_reason_code') == [status: 'REJECTED', answer_reason_code: 'LEGL']
        answer().cancellation == CancellationStatus.CANCELLATION_STATUS_REJECTED

        when:
        bank.payments.remove(id)
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(2, 2)
        row().status == 'PAID'
        bank.cancellations(id).size() == 1
    }

    def "a request that comes while the payment is on its way goes out once that call has ended"() {
        given:
        def open = new CountDownLatch(1)
        bank.onSend(id, after(open, takes(result)))
        app.calls.send(payment(id))
        soon.eventually { assert bank.sends(id).size() == 1 }

        when:
        requestCancellation()
        anotherIsCancelled()

        then:
        bank.cancellations(id).empty
        request().status == 'PENDING'

        when:
        open.countDown()

        then:
        settled(1, questions)
        bank.cancellations(id).size() == requests
        row().status == saved
        request().status == cancellation

        where:
        result | saved       | questions | requests | cancellation
        'PDNG' | 'CANCELLED' | 1         | 1        | 'ACCEPTED'
        'ACSC' | 'PAID'      | 0         | 0        | 'REJECTED'
    }

    def "a request that comes while an instance saves its send waits for that, and keeps the send"() {
        given:
        saveUnsent()
        def other = BankDatabase.dataSource().connection
        other.autoCommit = false

        def instance = JdbcClient.create(new SingleConnectionDataSource(other, true))

        when: "the other instance has picked the payment"
        instance.sql('SELECT id FROM payments WHERE id = ? FOR NO KEY UPDATE').param(id).query(String).single()
        def request = CompletableFuture.supplyAsync { requestCancellation() }
        soon.eventually {
            assert jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND usename = ?").param(BankDatabase.APP).query(Integer).single() == 1
        }

        and: "saves that it sends it"
        instance.sql("""
                UPDATE payments SET status = 'IN_PROGRESS', sends = 1, first_sent_at = now(), last_sent_at = now(), next_call = 'FIND_STATUS',
                    next_call_at = now() + INTERVAL '187 seconds', claimed_until = now() + INTERVAL '1 minute' WHERE id = ?""").param(id).update()
        other.commit()

        then:
        request.get().status == PaymentStatus.PAYMENT_STATUS_IN_PROGRESS
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 1]
        row().claimed_until != null

        cleanup:
        other?.close()
    }

    def "of many payments that are sent and cancelled at the same moment, each is paid once or never reaches the bank"() {
        given:
        def ids = (1..200).collect { UUID.randomUUID().toString() }
        ids.each {
            saveUnsent(it)
            // The send stays open for 0.2 seconds while cancellations arrive. Until then, this bank says that it does not have the payment, as a real one would.
            bank.onSend(it) { FictionalBank slow, HttpExchange call, String paymentId ->
                sleep(200)
                takes('ACSC')(slow, call, paymentId)
            }
        }

        when: "the app sends them in this order, the last ones only in an hour, and the customers cancel from the other end"
        jdbc.sql("""
                UPDATE payments SET next_call_at = now() - (200 - position) * INTERVAL '1 millisecond' + CASE WHEN position > 180 THEN INTERVAL '1 hour' ELSE INTERVAL '0' END
                FROM unnest(?) WITH ORDINALITY AS due (due_id, position) WHERE id = due_id""").param(ids as String[]).update()
        soon.eventually { assert row(ids.first()).sends == 1 }
        ids.reverse().collect { each -> Thread.startVirtualThread { app.calls.requestCancellation(cancellation('10.50', each)) } }*.join()

        then:
        def saved = [:]
        new PollingConditions(timeout: 5, delay: 0.1).eventually {
            jdbc.sql('SELECT id, status FROM payments WHERE id = ANY (?)').param(ids as String[]).query().listOfRows().each { saved[it.id] = it.status }
            assert saved.values().every { it in ['PAID', 'CANCELLED'] }
        }
        def wrong = ids.findAll { each -> bank.taken.count { it == each } != (saved[each] == 'PAID' ? 1 : 0) }
        wrong.empty

        and: "each side came first for some, so they met in between"
        saved[ids.first()] == 'PAID'
        saved[ids.last()] == 'CANCELLED'
    }

    def "a request that comes while the bank is asked for the status goes out after the answer"() {
        given:
        def open = new CountDownLatch(1)
        inProgress()
        bank.onStatus(id, after(open, says(200, [status: 'PDNG'])))
        timePasses(NOT_FOUND_COUNTS_AFTER)
        soon.eventually { assert bank.questions(id).size() == 1 }

        when:
        requestCancellation()
        open.countDown()

        then:
        settled(1, 2)
        bank.cancellations(id).size() == 1
        row().status == 'CANCELLED'
    }

    def "Cancel changes nothing about a payment that was sent"() {
        given:
        inProgress()

        when:
        def answer = cancel()

        then:
        answer.status == PaymentStatus.PAYMENT_STATUS_IN_PROGRESS
        answer.cancellation == CancellationStatus.CANCELLATION_STATUS_UNSPECIFIED
        requests().empty
    }

    def "a payment with a result is not cancelled any more"() {
        given:
        app.calls.send(payment(id))
        settled(1, 0)

        when:
        def answers = [requestCancellation(), cancel()]

        then:
        answers*.status == [PaymentStatus.PAYMENT_STATUS_PAID] * 2
        requests().empty
    }

    def "#calls make one request, with its first time, and #who as where it came from"() {
        given:
        bank.onStatus(id, *([noAnswer()] * 3))
        this."${calls[0]}"()
        settled(0, 1)
        def before = request()

        when:
        calls.drop(1).each { this."$it"() }

        then:
        request() == before + [requested_by: who, reason_code: who == 'CUSTOMER' ? 'CUST' : 'TECH']
        row().status == 'PENDING'

        where:
        calls                                                       | who
        ['cancel', 'cancel']                                        | 'TIME_LIMIT'
        ['cancel', 'requestCancellation']                           | 'CUSTOMER'
        ['requestCancellation', 'cancel', 'requestCancellation']    | 'CUSTOMER'
    }

    def "the customer's request takes over the one of the proxy, and the bank gets one"() {
        given: "a bank that does not have the payment after the last send, and does not decide"
        bank.onSend(id, *([cutsTheConnection(false)] * 3))
        bank.onCancellation(id, says(200, [status: 'PDCR']))
        app.calls.send(payment(id))
        settled(1, 0)
        [2, 3].each {
            timePasses(NOT_FOUND_COUNTS_AFTER)
            settled(it, it - 1)
        }
        timePasses(NOT_FOUND_COUNTS_AFTER)
        settled(3, 4)

        when:
        requestCancellation()

        then:
        request().subMap('requested_by', 'reason_code', 'messages') == [requested_by: 'CUSTOMER', reason_code: 'TECH', messages: 1]
        bank.cancellations(id).size() == 1
    }

    def "an answer about #what does not count, and a person is told"() {
        given:
        inProgress()
        bank.onCancellation(id, says(200, [status: 'CNCL'] + wrong))
        bank.onStatus(id, says(200, [status: 'PDNG']))

        when:
        requestCancellation()

        then:
        settled(1, 1)
        request().subMap('status', 'answer') == [status: 'PENDING', answer: null]
        errors().size() == 1

        where:
        what               | wrong
        'another payment'  | [paymentId: 'x']
        'another request'  | [cancellationRequestId: 'x']
        'another amount'   | [amount: '10.51']
        'another currency' | [currency: 'EUR']
        'an unknown code'  | [status: 'WHAT']
    }

    def "a cancellation with another amount is refused"() {
        given:
        inProgress()

        when:
        app.calls.requestCancellation(cancellation('10.51'))

        then:
        def refused = thrown(StatusRuntimeException)
        refused.status.code == Status.Code.ALREADY_EXISTS
        requests().empty
    }

    /** The client asks a second time by itself when a connection ends without an answer. After an error page it does not. */
    private static Closure noAnswer() {
        says(500, 'error')
    }

    private Payment cancel() {
        app.calls.cancel(CancelRequest.newBuilder().setPaymentId(id).setAmount(cancellation().amount).build()).payment
    }

    private Payment requestCancellation() {
        app.calls.requestCancellation(cancellation()).payment
    }

    private RequestCancellationRequest cancellation(String amount = '10.50', String paymentId = id) {
        RequestCancellationRequest.newBuilder().setPaymentId(paymentId).setAmount(Money.newBuilder().setValue(amount).setCurrency('USD')).build()
    }

    private void inProgress() {
        bank.onSend(id, takes('PDNG'))
        app.calls.send(payment(id))
        settled(1, 0)
    }

    /** The app takes the oldest work first. So what was due before is not taken any more. */
    private void anotherIsSent() {
        def another = UUID.randomUUID().toString()
        app.calls.send(payment(another))
        soon.eventually { assert bank.sends(another).size() == 1 }
    }

    private void anotherIsCancelled() {
        def another = UUID.randomUUID().toString()
        app.calls.requestCancellation(cancellation('10.50', another))
        soon.eventually { assert row(another).status == 'CANCELLED' }
    }

    private List<Map<String, Object>> requests() {
        jdbc.sql('SELECT * FROM cancellation_requests WHERE payment_id = ?').param(id).query().listOfRows()
    }

    private Map<String, Object> request() {
        requests().first()
    }

    private boolean nextCallIsIn(long least, long most) {
        def millis = row().next_call_at.time - System.currentTimeMillis()
        millis > least && millis <= most + 100
    }
}
