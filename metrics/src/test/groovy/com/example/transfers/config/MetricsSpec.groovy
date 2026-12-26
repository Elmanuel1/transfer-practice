package com.example.transfers.config

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.time.Instant
import java.util.concurrent.TimeUnit

class MetricsSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def metrics = new Metrics(registry)

    def "a counter is there with zero before anything happens"() {
        when:
        def counter = metrics.counter('things.failed', 'Things that failed')

        then:
        registry.get('things.failed').counter().count() == 0

        when:
        counter.increment()

        then:
        registry.get('things.failed').counter().count() == 1
    }

    def "counters with the same name and other tags count apart"() {
        given:
        def good = metrics.counter('things', 'Things', 'result', 'good')
        metrics.counter('things', 'Things', 'result', 'bad')

        when:
        good.increment()

        then:
        registry.get('things').tag('result', 'good').counter().count() == 1
        registry.get('things').tag('result', 'bad').counter().count() == 0
    }

    def "an age follows the moment, also when nobody else keeps the lambda"() {
        given:
        def since = Instant.now().minusSeconds(600)
        metrics.age('things.age', 'Time since the last thing', { since })
        System.gc()

        expect:
        age() >= 600

        when:
        since = Instant.now()

        then:
        age() < 10

        when: "a moment by a clock that is ahead"
        since = Instant.now().plusSeconds(60)

        then:
        age() == 0
    }

    private double age() {
        registry.get('things.age').timeGauge().value(TimeUnit.SECONDS)
    }
}
