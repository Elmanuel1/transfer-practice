package com.example.bankproxy.apis.payment

import com.example.bankproxy.config.BankProxyProperties
import com.example.bankproxy.services.payment.PaymentService
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class SendJobSpec extends Specification {

    def paymentService = Stub(PaymentService)
    def properties = new BankProxyProperties('PARTNER', null, null, null, null, Duration.ofSeconds(1), null, 1, 1, 3, null, null, [], true, null, null, null, null, null, null)
    @AutoCleanup('stop')
    def sendJob = new SendJob(paymentService, properties)

    @Timeout(5)
    def "while old payments are stopped, the bank is still tested, and stopping ends once it is back"() {
        given: "more old payments than this test has time for, and a bank that answers the third test"
        def tests = new AtomicInteger()
        paymentService.saveNextSends(_) >> { tests.incrementAndGet(); [] }
        paymentService.stopNextUnsent() >> { tests.get() < 3 }

        when:
        sendJob.giveUpLateSends()

        then:
        tests.get() >= 3
    }

    def "late repeats go to the check job batch after batch, until one is not full"() {
        given:
        def batches = [true, true, false]
        paymentService.checkNextLateRepeats(1) >> { batches.removeFirst() }

        when:
        sendJob.giveUpLateSends()

        then:
        batches.empty
    }

    def "a database that fails while payments are stopped does not end the work"() {
        given:
        paymentService.saveNextSends(_) >> []
        paymentService.stopNextUnsent() >> { throw new IllegalStateException('the database is down') }

        when:
        sendJob.giveUpLateSends()

        then:
        noExceptionThrown()
    }
}
