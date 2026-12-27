package com.example.bankproxy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.bank.generated.*
import io.grpc.Status
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthGrpc
import org.slf4j.LoggerFactory

import static com.example.bank.generated.PaymentStatus.PAYMENT_STATUS_MISSING
import static io.grpc.health.v1.HealthCheckResponse.ServingStatus.SERVING

// The app under test is the proxy of PARTNER.
class BankNameSpec extends ProxySpecification {

    def log = new ListAppender<ILoggingEvent>()
    def appLog = LoggerFactory.getLogger('com.example.bankproxy') as Logger

    def setup() {
        log.start()
        appLog.addAppender(log)
    }

    def cleanup() {
        appLog.detachAppender(log)
    }

    def "each call that names #bank is refused, saves nothing, and tells a person"() {
        given:
        def money = Money.newBuilder().setValue('10.50').setCurrency('USD')
        def other = TestCaller.of(channel, bank)
        def calls = [
                { other.send(payment().build()) },
                { other.find(FindRequest.newBuilder().addPaymentIds(id).build()) },
                { other.cancel(CancelRequest.newBuilder().setPaymentId(id).setAmount(money).build()) },
                { other.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id).setAmount(money).build()) },
                { other.findReturns(FindReturnsRequest.defaultInstance) },
                { other.confirmReturn(ConfirmReturnRequest.newBuilder().setPaymentId(id).build()) }]

        expect: "all calls of the contract are here"
        calls.size() == BankPaymentsGrpc.serviceDescriptor.methods.size()

        when:
        def refused = calls.collect { failure(it) }

        then:
        refused*.code.unique() == [Status.Code.INVALID_ARGUMENT]
        refused*.description.unique() == ['This is the proxy of the bank PARTNER']
        log.list*.level == [Level.ERROR] * calls.size()
        log.list.every { it.formattedMessage.startsWith("Refused a call for the bank $bank, because this is the proxy of PARTNER") }
        find(id)*.status == [PAYMENT_STATUS_MISSING]

        where:
        bank << ['NORTH', 'partner', '']
    }

    def "a call that names no bank is refused"() {
        expect:
        failure { BankPaymentsGrpc.newBlockingStub(channel).send(payment().build()) }.code == Status.Code.INVALID_ARGUMENT
        find(id)*.status == [PAYMENT_STATUS_MISSING]
    }

    def "a health check needs no bank"() {
        expect:
        HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.defaultInstance).status == SERVING
    }
}
