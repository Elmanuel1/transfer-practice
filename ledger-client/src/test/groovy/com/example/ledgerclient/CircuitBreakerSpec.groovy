package com.example.ledgerclient

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.generated.*
import com.example.ledgerclient.config.LedgerClientConfig
import com.example.ledgerclient.exception.LedgerReadFailedException
import com.example.ledgerclient.exception.LedgerUnavailableException
import com.example.ledgerclient.models.ledger.LedgerAnswer
import com.example.ledgerclient.models.ledger.LedgerRequest
import io.grpc.Status
import org.slf4j.LoggerFactory
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CompletableFuture

class CircuitBreakerSpec extends Specification {

    static final LedgerRequest BACK = new LedgerRequest.Return(false)
    static final LedgerAnswer RECORDED = new LedgerAnswer.Recorded()
    static final LedgerAnswer DOWN = new LedgerAnswer.NoAnswer('UNAVAILABLE')
    static final LedgerAnswer NOT_CALLED = new LedgerAnswer.NoAnswer('BREAKER_OPEN')

    @AutoCleanup
    FakeLedger instance = new FakeLedger()
    @AutoCleanup
    TestCaller ledger = TestCaller.patient(instance.port)
    ListAppender<ILoggingEvent> log = new ListAppender<>()

    def setup() {
        log.start()
        logger().addAppender(log)
    }

    def cleanup() {
        logger().detachAppender(log)
    }

    def "a ledger that is down is called no more, is tested with 3 calls, and is called again when it is back"() {
        given: "10 of the last 20 calls get an answer"
        assert (1..10).every { record() == RECORDED }

        when:
        instance.failure = Status.UNAVAILABLE

        then: "the 20th call opens it, and the next ones are not made"
        (1..10).every { record() == DOWN }
        (1..5).every { record() == NOT_CALLED }
        instance.received.size() == 20
        isOpen('writer')

        when: "the wait is over, and the ledger is still down"
        sleep(1100)

        then:
        [record(), record(), record(), record()] == [DOWN, DOWN, DOWN, NOT_CALLED]
        instance.received.size() == 23
        isOpen('writer')

        when: "it is back"
        sleep(1100)
        instance.failure = null

        then:
        (1..30).every { record() == RECORDED }
        !isOpen('writer')

        and: "each change has one line, and each call is counted"
        log.list.collect { [it.level.toString(), it.formattedMessage] } == [
                ['WARN', 'This app stops calling the ledger (writer): at least 50% of the last 20 calls got no answer'],
                ['INFO', 'This app calls the ledger again (writer)']]
        calls('Record') == [recorded: 40, refused: 0, error: 0, no_answer: 13, breaker_open: 6]
    }

    def "only 3 of many calls at the same time test the ledger"() {
        given:
        instance.failure = Status.UNAVAILABLE
        20.times { record() }
        sleep(1100)
        instance.failure = null
        instance.received.clear()
        instance.delay = Duration.ofMillis(500)

        when:
        def answers = (1..12).collect { CompletableFuture.supplyAsync({ record() }, { Thread.startVirtualThread(it) }) }*.get()

        then:
        answers.count(RECORDED) == 3
        answers.count(NOT_CALLED) == 9
        instance.received.size() == 3
    }

    def "a #outcome is an answer, so it does not open the breaker"() {
        given:
        instance.answer = RecordResponse.newBuilder().setAnswer(Answer.newBuilder().setOutcome(outcome).setReason(reason)).build()

        expect:
        (1..40).every { record() == expected }
        instance.received.size() == 40
        !isOpen('writer')
        calls('Record')[result] == 40

        where:
        outcome                 | reason                           | expected                                                            | result
        Outcome.OUTCOME_REFUSED | Reason.REASON_INSUFFICIENT_FUNDS | new LedgerAnswer.Refused(LedgerAnswer.Reason.INSUFFICIENT_FUNDS) | 'refused'
        Outcome.OUTCOME_ERROR   | Reason.REASON_INVALID_REQUEST    | new LedgerAnswer.Error('REASON_INVALID_REQUEST')                    | 'error'
    }

    def "an open breaker of #open leaves the others closed"() {
        given:
        instance.failure = Status.RESOURCE_EXHAUSTED
        20.times { failed { ledger."$read"('acc_a') } }
        instance.received.clear()

        when:
        instance.failure = null

        then:
        record() == RECORDED
        isOpen(open)
        !isOpen(closed)

        when:
        instance.answer = FindBalancesResponse.defaultInstance

        then:
        ledger."$otherRead"('acc_a') == []
        failed { ledger."$read"('acc_a') } instanceof LedgerUnavailableException
        instance.received.size() == 2
        calls(call) == [answered: 0, error: 0, no_answer: 20, breaker_open: 1]
        calls(otherCall) == [answered: 1, error: 0, no_answer: 0, breaker_open: 0]

        where:
        open             | read                     | call                 | closed           | otherRead                | otherCall
        'reader'         | 'findBalances'           | 'FindBalances'       | 'posted_balance' | 'findBalancesWithPosted' | 'FindPostedBalances'
        'posted_balance' | 'findBalancesWithPosted' | 'FindPostedBalances' | 'reader'         | 'findBalances'           | 'FindBalances'
    }

    def "the breaker of the reader waits longer than that of the writer"() {
        given:
        instance.failure = Status.UNAVAILABLE
        20.times {
            record()
            failed { ledger.findEntries('acc_a', 0) }
        }
        instance.failure = null

        when:
        sleep(1100)

        then:
        record() == RECORDED

        when:
        ledger.findEntries('acc_a', 0)

        then:
        thrown(LedgerUnavailableException)
        calls('FindEntries') == [answered: 0, error: 0, no_answer: 20, breaker_open: 1]
    }

    def "a read that the ledger answers with #status does not open the breaker"() {
        given:
        instance.failure = status

        expect:
        (1..40).every { failed { ledger.findBalances('wrong') } instanceof LedgerReadFailedException }
        !isOpen('reader')
        calls('FindBalances') == [answered: 0, error: 40, no_answer: 0, breaker_open: 0]

        where:
        status << [Status.INVALID_ARGUMENT, Status.INTERNAL]
    }

    private LedgerAnswer record() {
        ledger.record('tr_1', BACK)
    }

    private boolean isOpen(String target) {
        ledger.metrics.get('ledger.breaker.open').tag('target', target).gauge().value() == 1
    }

    private Map<String, Integer> calls(String call) {
        ledger.metrics.get('ledger.calls').tag('call', call).counters().collectEntries { [it.id.getTag('result'), it.count() as int] }
    }

    private static Exception failed(Closure call) {
        try {
            call()
            null
        } catch (Exception failure) {
            failure
        }
    }

    private static Logger logger() {
        LoggerFactory.getLogger(LedgerClientConfig) as Logger
    }
}
