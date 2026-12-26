package com.example.transfers.config

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.time.Duration

class RequestListenerSpec extends Specification {

    static final List<String> TOPICS = ['requests', 'requests-retry-0', 'requests-retry-1']

    def registry = new SimpleMeterRegistry()
    def handler = Mock(RequestHandler)
    def listener = new RequestListener(handler, TOPICS, new Metrics(registry))

    def "a request is given to the app once, and nothing is counted"() {
        when:
        listener.receive(new WaitingRequest('tr', 'DELIVER'), 'requests')

        then:
        1 * handler.handle('tr')
        registry.meters.empty
    }

    def "a message without a request is skipped"() {
        when:
        listener.receive(message, 'requests')

        then:
        0 * handler._

        where:
        message << [new WaitingRequest('tr', null), null]
    }

    def "without an answer on #topic, the request goes to the next topic"() {
        given:
        handler.handle('tr') >> { throw new IllegalStateException('no answer') }

        when:
        listener.receive(new WaitingRequest('tr', 'DELIVER'), topic)

        then:
        thrown(IllegalStateException)
        registry.meters.empty

        where:
        topic << TOPICS.init()
    }

    def "without an answer at the last try, the request is counted and not tried again"() {
        given:
        handler.handle('tr') >> { throw new IllegalStateException('no answer') }

        when:
        listener.receive(new WaitingRequest('tr', 'DELIVER'), TOPICS.last())

        then:
        noExceptionThrown()
        registry.get('transfer.requests.exhausted').tag('request', 'DELIVER').counter().count() == 1
    }
}
