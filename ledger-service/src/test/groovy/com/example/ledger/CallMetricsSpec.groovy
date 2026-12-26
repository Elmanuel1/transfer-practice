package com.example.ledger

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import spock.util.concurrent.PollingConditions

class CallMetricsSpec extends LedgerSpecification {

    @Autowired
    MeterRegistry registry

    def "each call is timed, with the limits of the histogram"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        record(send: money(alice, BOB_OUTSIDE, 40))

        then: 'the call is counted just after its answer is sent'
        new PollingConditions(timeout: 5).eventually {
            def calls = registry.find('grpc.server').timers().findAll { it.id.tags*.value.contains('Record') }
            assert calls
            assert calls.every { it.count() > 0 && it.takeSnapshot().histogramCounts().length == 13 }
        }
    }
}
