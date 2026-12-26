package com.example.ledger

import com.example.ledger.generated.Outcome
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import spock.util.concurrent.PollingConditions

class MetricsSpec extends LedgerSpecification {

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

    def "every counter is there from the start, also those that never counted"() {
        expect:
        registry.find('ledger.requests').tag('call', 'Record').counters().size() == 5 * 6
        registry.find('ledger.requests').tag('call', 'Confirm').counters().size() == 5 * 7
        registry.find('ledger.requests.unanswered').counters()*.id*.getTag('reason') as Set ==
                ['not_the_writer', 'queue_full', 'caller_gone', 'not_saved', 'failed'] as Set
        registry.find('ledger.batch.failures').counters()*.id*.getTag('reason') as Set ==
                ['request_failed', 'balance_changed', 'save_failed', 'connection_lost', 'lock_lost', 'java_error'] as Set
        registry.find('ledger.save.duration').timers()*.id*.getTag('result') as Set == ['saved', 'refused_by_check', 'failed'] as Set
    }

    def "a payment is counted and timed, and none of its ids is in a tag"() {
        given:
        def alice = newAccount(USD: 100)
        def counted = { registry.get('ledger.requests').tags('call', 'Record', 'request', 'send', 'outcome', 'recorded').counter().count() }
        def before = counted()

        when:
        def answer = record(send: money(alice, BOB_OUTSIDE, 40))

        then:
        answer.outcome == Outcome.OUTCOME_RECORDED
        new PollingConditions(timeout: 5).eventually { assert counted() > before }
        registry.get('ledger.writer.active').gauge().value() == 1
        ['ledger.queue.duration', 'ledger.save.duration'].every { registry.get(it).timers().every { it.takeSnapshot().histogramCounts().length == 13 } }
        with(registry.get('ledger.batch.size').summary()) {
            count() > 0
            takeSnapshot().histogramCounts()*.bucket() == [1, 5, 20, 100, 200, 500]
        }

        and:
        // The library adds 'le', the limit of a histogram.
        def ledgerTags = registry.meters.findAll { it.id.name.startsWith('ledger.') }*.id*.tags.flatten()
        ledgerTags*.key as Set == ['call', 'request', 'outcome', 'reason', 'result', 'le'] as Set
        !ledgerTags*.value.any { it.contains(transfer) || it.contains(alice) }
    }
}
