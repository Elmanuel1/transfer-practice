package com.example.bankclient

import com.example.bank.generated.*
import com.example.bankclient.exception.BankProxyFailedException
import com.example.bankclient.models.payment.CancelledBy as Cause
import com.example.bankclient.models.payment.PaymentAnswer
import com.example.bankclient.models.payment.PaymentOrder
import com.example.bankclient.models.payment.Receiver as To
import com.example.bankclient.models.payment.Sender as From
import com.example.bankclient.models.returnedpayment.ReturnedPayment
import com.google.protobuf.Timestamp
import io.grpc.Status
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.bank.generated.CancellationStatus.*
import static com.example.bank.generated.CancelledBy.*
import static com.example.bank.generated.PaymentStatus.*
import static com.example.transfers.models.bank.Bank.NORTH
import static com.example.transfers.models.bank.Bank.PARTNER
import static com.example.transfers.models.currency.Currency.EUR
import static com.example.transfers.models.currency.Currency.JPY

// The fixed waits are how slow the proxy is, the time that an open breaker waits, and an outage of 6 seconds: only after its third try
// does gRPC wait longer than the breaker.
class BankProxyClientSpec extends Specification {

    static final PaymentOrder ORDER = new PaymentOrder('tr', 92.50, EUR, new From('acc_a', 'Ada', 'Main 1', '10115', 'Berlin', 'DE'),
            new To('Bo', 'DEUTDEFF', 'DE89'), 'rent')
    // So a slow machine does not fail a test that is not about time.
    static final List<String> PATIENT = ['partner', 'north'].collect { "--spring.grpc.client.channel.bank-proxy-${it}.default.deadline=10s".toString() }

    @Shared
    @AutoCleanup
    FakeProxy partner = new FakeProxy()

    @Shared
    @AutoCleanup
    FakeProxy north = new FakeProxy()

    @Shared
    @AutoCleanup
    TestCaller banks = TestCaller.of(partner, north, *PATIENT, '--bank-client.list-deadline=10s', '--bank-client.breaker.calls=1000')

    def setup() {
        [partner, north]*.reset()
    }

    def "a payment reaches the proxy of its bank with all that it says, and no other proxy"() {
        when:
        def answer = banks.send(NORTH, ORDER)

        then:
        answer == new PaymentAnswer.Pending()
        partner.received.empty
        north.received == [SendRequest.newBuilder().setPaymentId('tr').setAmount(money('92.50', 'EUR')).setMessage('rent')
                .setSender(Sender.newBuilder().setAccountId('acc_a').setName('Ada').setStreet('Main 1').setPostcode('10115').setTown('Berlin').setCountry('DE'))
                .setReceiver(Receiver.newBuilder().setName('Bo').setBank('DEUTDEFF').setAccountNumber('DE89')).build()]
    }

    def "every call names the bank that it is for"() {
        given:
        def proxies = [(PARTNER): partner, (NORTH): north]

        when: "the answers are of another call, so not each of them can be read"
        proxies.keySet().each { bank ->
            [{ banks.send(bank, ORDER) }, { banks.cancel(bank, 'tr', 92.50, EUR) }, { banks.requestCancellation(bank, 'tr', 92.50, EUR) },
             { banks.find(bank, ['tr']) }, { banks.findReturns(bank) }, { banks.confirmReturn(bank, 'tr') }].each { call ->
                try {
                    call()
                } catch (BankProxyFailedException ignored) {
                }
            }
        }

        then:
        proxies.values().every { it.received.size() == 6 }
        proxies.every { bank, proxy -> proxy.namedBanks == [bank.name()] as Set }
    }

    def "the text of a payment shows no name, address, account number or message"() {
        expect:
        "$ORDER ${ORDER.sender()} ${ORDER.receiver()}" == 'PaymentOrder[tr] Sender[***] Receiver[***]'
    }

    def "an amount is never written with an exponent, and a payment needs no message"() {
        when:
        banks.send(PARTNER, new PaymentOrder('tr', 1E+3, JPY, ORDER.sender(), ORDER.receiver(), null))

        then:
        with(partner.received.first() as SendRequest) {
            amount == money('1000', 'JPY')
            message == ''
        }
    }

    def "the two ways to cancel reach the proxy as different calls"() {
        given:
        def cancelled = Payment.newBuilder().setPaymentId('tr').setStatus(PAYMENT_STATUS_CANCELLED).setCancelledBy(CANCELLED_BY_CUSTOMER)

        when:
        partner.answer = CancelResponse.newBuilder().setPayment(cancelled).build()

        then:
        banks.cancel(PARTNER, 'tr', 92.50, EUR) == new PaymentAnswer.Cancelled(Cause.CUSTOMER)

        when:
        partner.answer = RequestCancellationResponse.newBuilder().setPayment(cancelled).build()

        then:
        banks.requestCancellation(PARTNER, 'tr', 92.50, EUR) == new PaymentAnswer.Cancelled(Cause.CUSTOMER)
        partner.received == [CancelRequest.newBuilder().setPaymentId('tr').setAmount(money('92.50', 'EUR')).build(),
                             RequestCancellationRequest.newBuilder().setPaymentId('tr').setAmount(money('92.50', 'EUR')).build()]
    }

    def "#fields is #expected"() {
        given:
        partner.answer = SendResponse.newBuilder().setPayment(payment('tr', fields)).build()

        expect:
        banks.send(PARTNER, ORDER) == expected

        where:
        fields                                                                                     | expected
        [status: PAYMENT_STATUS_PENDING]                                                           | new PaymentAnswer.Pending()
        [status: PAYMENT_STATUS_PENDING, cancellation: CANCELLATION_STATUS_PENDING]                | new PaymentAnswer.Pending()
        [status: PAYMENT_STATUS_IN_PROGRESS]                                                       | new PaymentAnswer.InProgress(false)
        [status: PAYMENT_STATUS_IN_PROGRESS, cancellation: CANCELLATION_STATUS_PENDING]            | new PaymentAnswer.InProgress(false)
        [status: PAYMENT_STATUS_IN_PROGRESS, cancellation: CANCELLATION_STATUS_ACCEPTED]           | new PaymentAnswer.InProgress(false)
        [status: PAYMENT_STATUS_IN_PROGRESS, cancellation: CANCELLATION_STATUS_REJECTED]           | new PaymentAnswer.InProgress(true)
        [status: PAYMENT_STATUS_PAID]                                                              | new PaymentAnswer.Paid()
        [status: PAYMENT_STATUS_NOT_PAID, reasonCode: 'AC04']                                      | new PaymentAnswer.NotPaid('AC04')
        [status: PAYMENT_STATUS_NOT_PAID]                                                          | new PaymentAnswer.NotPaid(null)
        [status: PAYMENT_STATUS_CANCELLED, cancelledBy: CANCELLED_BY_TIME_LIMIT]                   | new PaymentAnswer.Cancelled(Cause.TIME_LIMIT)
        [status: PAYMENT_STATUS_CANCELLED, cancelledBy: CANCELLED_BY_BANK_UNAVAILABLE]             | new PaymentAnswer.Cancelled(Cause.BANK_UNAVAILABLE)
        [status: PAYMENT_STATUS_CANCELLED, cancelledBy: CANCELLED_BY_NOT_FOUND]                    | new PaymentAnswer.Cancelled(Cause.NOT_FOUND)
        [status: PAYMENT_STATUS_CANCELLED]                                                         | new PaymentAnswer.Cancelled(null)
        [status: PAYMENT_STATUS_CANCELLED, cancelledByValue: 99]                                   | new PaymentAnswer.Cancelled(null)
        [status: PAYMENT_STATUS_UNSPECIFIED]                                                       | new PaymentAnswer.NoAnswer('PAYMENT_STATUS_UNSPECIFIED')
        [statusValue: 99]                                                                          | new PaymentAnswer.NoAnswer('UNRECOGNIZED')
    }

    def "a call that ends with #code is made once, and is #expected"() {
        given:
        partner.failure = Status.fromCode(code)

        expect:
        banks.send(PARTNER, ORDER) == expected
        partner.received.size() == 1

        where:
        code                          | expected
        Status.Code.UNAVAILABLE       | new PaymentAnswer.NoAnswer('UNAVAILABLE')
        Status.Code.INTERNAL          | new PaymentAnswer.NoAnswer('INTERNAL')
        Status.Code.UNIMPLEMENTED     | new PaymentAnswer.NoAnswer('UNIMPLEMENTED')
        Status.Code.ALREADY_EXISTS    | new PaymentAnswer.Error('ALREADY_EXISTS')
        Status.Code.INVALID_ARGUMENT  | new PaymentAnswer.Error('INVALID_ARGUMENT')
    }

    def "one call finds many payments, and each of them has an answer"() {
        given:
        partner.answer = FindResponse.newBuilder()
                .addPayments(payment('paid', [status: PAYMENT_STATUS_PAID]))
                .addPayments(payment('missing', [status: PAYMENT_STATUS_MISSING]))
                .addPayments(payment('foreign', [status: PAYMENT_STATUS_PAID])).build()

        expect:
        banks.find(PARTNER, ['paid', 'missing', 'left out']) == [
                paid: new PaymentAnswer.Paid(), missing: new PaymentAnswer.Missing(), 'left out': new PaymentAnswer.NoAnswer('LEFT_OUT')]
        (partner.received.first() as FindRequest).paymentIdsList == ['paid', 'missing', 'left out']
    }

    def "returns are read with all that they say, and confirmed one by one"() {
        given:
        def at = Instant.parse('2026-01-01T10:00:00.123456Z')
        def received = Timestamp.newBuilder().setSeconds(at.epochSecond).setNanos(at.nano)
        partner.answer = FindReturnsResponse.newBuilder()
                .addReturns(Return.newBuilder().setPaymentId('tr_1').setAmount(money('92.50', 'EUR')).setReasonCode('AC04').setReceivedAt(received))
                .addReturns(Return.newBuilder().setPaymentId('tr_2').setAmount(money('1000', 'JPY')).setReceivedAt(received)).build()

        expect:
        banks.findReturns(PARTNER) == [new ReturnedPayment('tr_1', 92.50, EUR, 'AC04', at), new ReturnedPayment('tr_2', 1000, JPY, null, at)]

        when:
        partner.answer = ConfirmReturnResponse.defaultInstance
        banks.confirmReturn(PARTNER, 'tr_1')

        then:
        partner.received.last() == ConfirmReturnRequest.newBuilder().setPaymentId('tr_1').build()
    }

    def "a list that gets no answer, or one that this app cannot read, is an exception"() {
        when:
        partner.failure = Status.UNAVAILABLE
        call.call(banks)

        then:
        def failed = thrown(BankProxyFailedException)
        failed.message == 'The proxy of the bank PARTNER gave no answer that this app can use'

        when:
        partner.failure = null
        partner.answer = FindReturnsResponse.newBuilder().addReturns(Return.newBuilder().setAmount(money('1', 'XXX'))).build()
        banks.findReturns(PARTNER)

        then:
        thrown(BankProxyFailedException)

        where:
        call << [{ it.find(PARTNER, ['tr']) }, { it.findReturns(PARTNER) }, { it.confirmReturn(PARTNER, 'tr') }]
    }

    def "a proxy that is too slow gives no answer about a payment or a return after 1 second, and has more time for a list"() {
        given: "with the settings of every app, and a connection that is open"
        def caller = TestCaller.of(partner, north)
        connect(caller)
        partner.delay = Duration.ofMillis(1500)

        when:
        def started = System.nanoTime()
        def answer = caller.send(PARTNER, ORDER)
        def waited = Duration.ofNanos(System.nanoTime() - started)

        then:
        answer == new PaymentAnswer.NoAnswer('DEADLINE_EXCEEDED')
        waited < Duration.ofMillis(1400)

        when:
        caller.confirmReturn(PARTNER, 'tr')

        then:
        thrown(BankProxyFailedException)

        when:
        partner.answer = FindResponse.newBuilder().addPayments(payment('tr', [status: PAYMENT_STATUS_PAID])).build()

        then:
        caller.find(PARTNER, ['tr']) == [tr: new PaymentAnswer.Paid()]

        cleanup:
        caller?.close()
    }

    def "a proxy that is down is not called for a while, and the one of the other bank still is"() {
        given:
        def caller = TestCaller.of(partner, north, *PATIENT, '--bank-client.breaker.calls=4', '--bank-client.breaker.open-for=1s')
        partner.failure = Status.UNAVAILABLE

        when:
        4.times { caller.send(PARTNER, ORDER) }
        def calls = partner.received.size()

        then:
        caller.send(PARTNER, ORDER) == new PaymentAnswer.NoAnswer('BREAKER_OPEN')
        partner.received.size() == calls
        [caller.breakerOpen('PARTNER'), caller.breakerOpen('NORTH')] == [1, 0]
        caller.send(NORTH, ORDER) == new PaymentAnswer.Pending()

        when: "a list is asked for"
        caller.find(PARTNER, ['tr'])

        then:
        thrown(BankProxyFailedException)
        partner.received.size() == calls

        when: "it is back"
        partner.failure = null
        sleep(1100)

        then:
        (1..3).every { caller.send(PARTNER, ORDER) == new PaymentAnswer.Pending() }
        caller.breakerOpen('PARTNER') == 0

        cleanup:
        caller?.close()
    }

    // By itself, gRPC would try at about 1, 3 and 5 seconds, and then not before the 7th.
    def "a proxy that starts again after 6 seconds answers the next test calls"() {
        given:
        def proxy = new FakeProxy()
        proxy.reset()
        def caller = TestCaller.of(proxy, north, *PATIENT, '--bank-client.breaker.calls=4', '--bank-client.breaker.open-for=1s')
        assert caller.send(PARTNER, ORDER) == new PaymentAnswer.Pending()
        def port = proxy.port
        proxy.close()
        def back = System.nanoTime() + 6_300_000_000

        when:
        // Ends with an open breaker. In the middle of its test calls, those that failed would count after the restart.
        while (caller.send(PARTNER, ORDER) != new PaymentAnswer.NoAnswer('BREAKER_OPEN') || System.nanoTime() < back) {
            assert System.nanoTime() < back + 5_000_000_000
            sleep(20)
        }
        proxy = new FakeProxy(Duration.ofDays(1), port)
        proxy.reset()
        sleep(1100)

        then:
        (1..3).every { caller.send(PARTNER, ORDER) == new PaymentAnswer.Pending() }

        cleanup:
        caller?.close()
        proxy?.close()
    }

    def "a proxy that refuses calls is up, so it is still called"() {
        given:
        def caller = TestCaller.of(partner, north, *PATIENT, '--bank-client.breaker.calls=4')
        partner.failure = Status.INVALID_ARGUMENT

        when:
        8.times { caller.send(PARTNER, ORDER) }

        then:
        partner.received.size() == 8

        cleanup:
        caller?.close()
    }

    def "an app without the address of a bank does not start"() {
        when:
        new TestCaller("--bank-client.partner-target=$partner.target".toString())

        then:
        def failed = thrown(Exception)
        failed.message.contains('bank-client.north-target')
    }

    private void connect(TestCaller caller) {
        partner.answer = FindReturnsResponse.defaultInstance
        caller.findReturns(PARTNER)
        partner.reset()
    }

    private static Money money(String value, String currency) {
        Money.newBuilder().setValue(value).setCurrency(currency).build()
    }

    private static Payment payment(String id, Map<String, Object> fields) {
        def payment = Payment.newBuilder().setPaymentId(id)
        fields.each { name, value -> payment."$name" = value }
        payment.build()
    }
}
