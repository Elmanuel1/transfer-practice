package com.example.transfers.config

import com.example.transfers.exception.NoAnswerException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

class RequestListenerSpec extends Specification {

    static final List<String> TOPICS = ['requests', 'requests-retry-0', 'requests-retry-1']
    static final List<Throwable> FAILURES = [
            new IllegalStateException('balance 12.50'), new ClassCastException('balance 12.50'), new StackOverflowError('balance 12.50')]

    def registry = new SimpleMeterRegistry()
    def handler = Mock(RequestHandler) { requests() >> ['DELIVER', 'RETURN'] }
    def listener = new RequestListener(handler, TOPICS, new Metrics(registry))

    def "a request is given to the app once, and nothing is counted"() {
        when:
        listener.receive(new WaitingRequest('tr', 'DELIVER'), 'requests')

        then:
        1 * handler.handle('tr')
        exhausted('DELIVER') == 0
        exhausted('RETURN') == 0
    }

    def "a message without a request is skipped"() {
        when:
        listener.receive(message, 'requests')

        then:
        0 * handler.handle(*_)

        where:
        message << [new WaitingRequest('tr', null), null]
    }

    def "after #failure.class.simpleName on #topic, the request goes to the next topic, without the text of the failure"() {
        given:
        handler.handle('tr') >> { throw failure }

        when:
        listener.receive(new WaitingRequest('tr', 'DELIVER'), topic)

        then:
        def exception = thrown(NoAnswerException)
        exception.message == 'DELIVER of transfer tr has no answer yet'
        exception.cause == null
        exhausted('DELIVER') == 0
        exhausted('RETURN') == 0

        where:
        [topic, failure] << [TOPICS.init(), FAILURES].combinations()
    }

    def "after #failure.class.simpleName at the last try, the request is counted and not tried again"() {
        given:
        handler.handle('tr') >> { throw failure }

        when:
        listener.receive(new WaitingRequest('tr', 'DELIVER'), TOPICS.last())

        then:
        noExceptionThrown()
        exhausted('DELIVER') == 1
        exhausted('RETURN') == 0

        where:
        failure << FAILURES
    }

    private double exhausted(String request) {
        registry.get('transfer.requests.exhausted').tag('request', request).counter().count()
    }
}
