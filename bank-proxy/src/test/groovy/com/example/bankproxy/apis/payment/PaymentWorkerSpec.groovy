package com.example.bankproxy.apis.payment

import com.example.bankproxy.config.BankProxyProperties
import com.example.bankproxy.services.payment.PaymentService
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class PaymentWorkerSpec extends Specification {

    def paymentService = Stub(PaymentService)
    def properties = new BankProxyProperties('PARTNER', null, null, null, null, Duration.ofSeconds(1), null, 1, 1, 3, null, null, [], true, null, null, null, null, null, null)
    @AutoCleanup('destroy')
    def worker = new PaymentWorker(paymentService, properties)

    @Timeout(5)
    def "while old payments are stopped, the bank is still tested, and stopping ends once it is back"() {
        given: "more old payments than this test has time for, and a bank that answers the third test"
        def tests = new AtomicInteger()
        paymentService.saveNextSends(_) >> { tests.incrementAndGet(); [] }
        paymentService.claimNextFollowUpRequests(_) >> []
        paymentService.stopNextUnsent() >> { tests.get() < 3 }

        when:
        worker.callBank()

        then:
        tests.get() >= 3
    }

    def "a database that fails while payments are stopped does not end the work"() {
        given:
        paymentService.saveNextSends(_) >> []
        paymentService.claimNextFollowUpRequests(_) >> []
        paymentService.stopNextUnsent() >> { throw new IllegalStateException('the database is down') }

        when:
        worker.callBank()

        then:
        noExceptionThrown()
    }
}
