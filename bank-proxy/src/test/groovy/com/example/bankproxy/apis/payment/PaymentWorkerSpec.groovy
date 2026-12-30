package com.example.bankproxy.apis.payment

import com.example.bankproxy.config.BankProxyProperties
import com.example.bankproxy.services.payment.PaymentService
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class PaymentWorkerSpec extends Specification {

    def payments = Stub(PaymentService)
    def properties = new BankProxyProperties('PARTNER', null, null, null, null, Duration.ofSeconds(1), null, 1, 3, null, null, [], true, null, null, null, null, null)
    @AutoCleanup('destroy')
    def worker = new PaymentWorker(payments, properties)

    @Timeout(5)
    def "while old payments are stopped, the bank is still tested, and stopping ends once it is back"() {
        given: "more old payments than this test has time for, and a bank that answers the third test"
        def tests = new AtomicInteger()
        payments.saveNextSend() >> { tests.incrementAndGet(); Optional.empty() }
        payments.claimNextQuestion() >> Optional.empty()
        payments.stopNextUnsent() >> { tests.get() < 3 }

        when:
        worker.callBank()

        then:
        tests.get() >= 3
    }

    def "a database that fails while payments are stopped does not end the work"() {
        given:
        payments.saveNextSend() >> Optional.empty()
        payments.claimNextQuestion() >> Optional.empty()
        payments.stopNextUnsent() >> { throw new IllegalStateException('the database is down') }

        when:
        worker.callBank()

        then:
        noExceptionThrown()
    }
}
