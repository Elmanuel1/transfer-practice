package com.example.ledgerclient

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.generated.*
import com.example.ledgerclient.exception.LedgerReadFailedException
import com.example.ledgerclient.exception.LedgerUnavailableException
import com.example.ledgerclient.models.ledger.LedgerRequest
import com.example.ledgerclient.models.ledger.LedgerResult
import com.example.ledgerclient.models.ledger.RequestToConfirm
import com.example.transfers.clients.BreakerConfig
import com.example.transfers.clients.ServiceBreaker
import com.example.transfers.config.Metrics
import com.google.common.base.Throwables
import com.google.protobuf.Timestamp
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.grpc.ConnectivityState
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.bind.validation.BindValidationException
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

// The fixed waits are the time that an open breaker waits, and an outage of 6 seconds: only after its third try does gRPC wait longer
// than the breaker.
class CircuitBreakerSpec extends Specification {

    // A little longer than the wait of the writer's breaker.
    static final int WAIT = 2100
    static final LedgerRequest BACK = new LedgerRequest.Return(false)
    static final LedgerResult RECORDED = new LedgerResult.Recorded()
    static final LedgerResult DOWN = new LedgerResult.NoAnswer('UNAVAILABLE')
    static final LedgerResult NOT_CALLED = new LedgerResult.NoAnswer('BREAKER_OPEN')

    @AutoCleanup
    FakeLedger instance = new FakeLedger()
    @AutoCleanup
    TestCaller ledger = TestCaller.patient(instance.port, '--ledger.client.breaker.writer-wait=2s')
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
        sleep(WAIT)

        then:
        [record(), record(), record(), record()] == [DOWN, DOWN, DOWN, NOT_CALLED]
        instance.received.size() == 23
        isOpen('writer')

        when: "it is back"
        sleep(WAIT)
        instance.failure = null

        then:
        (1..30).every { record() == RECORDED }
        !isOpen('writer')

        and: "the first opening and the closing have one line each, and each call is counted"
        log.list.collect { [it.level.toString(), it.formattedMessage] } == [
                ['WARN', 'This app stops calling the ledger (writer): at least 50% of the last 20 calls got no answer'],
                ['INFO', 'This app calls the ledger again (writer)']]
        calls('Record') == [recorded: 40, refused: 0, error: 0, no_answer: 13, breaker_open: 6]
    }

    // By itself, gRPC would try at about 1, 3 and 5 seconds, and then not before the 7th.
    def "a #target that starts again after 6 seconds answers each test call, also when 50 calls come at once"() {
        given:
        instance.answer = answer
        def caller = TestCaller.patient(instance.port, "--ledger.client.breaker.$target-wait=2s")
        assert call(caller) == expected
        def port = instance.port
        instance.close()
        def back = System.nanoTime() + 6_300_000_000

        when:
        // Ends with an open breaker. In the middle of its test calls, those that failed would count after the restart.
        while (!isRefused { call(caller) } || System.nanoTime() < back) {
            assert System.nanoTime() < back + 5_000_000_000
            sleep(20)
        }
        instance = new FakeLedger(true, port)
        instance.answer = answer
        sleep(WAIT)
        def start = new CountDownLatch(1)
        def calls = (1..50).collect {
            CompletableFuture.supplyAsync({
                start.await()
                Object result = null
                def thrown = failure { result = call(caller) }
                thrown == null ? result : Throwables.getRootCause(thrown)
            }, { Thread.startVirtualThread(it) })
        }
        start.countDown()
        def answers = calls*.join()

        then: "3 test calls go through, and the others are answered too, or not made"
        answers.count(expected) >= 3
        !answers.any { it == DOWN || it instanceof StatusRuntimeException }

        cleanup:
        caller.close()

        where:
        target   | answer                               | expected | call
        'writer' | recorded()                           | RECORDED | { TestCaller it -> it.record('tr_1', BACK) }
        'reader' | FindBalancesResponse.defaultInstance | []       | { TestCaller it -> it.findBalances('acc_a') }
    }

    def "a call to confirm is made while payments are not, and counts for each request in it"() {
        given:
        def asked = ['tr_1', 'tr_2'].collect { new RequestToConfirm(it, BACK, false) }
        instance.failure = Status.UNAVAILABLE
        20.times { record() }
        instance.received.clear()

        expect:
        (1..30).every { failure { ledger.confirm(asked) } instanceof LedgerUnavailableException }
        instance.received.size() == 30
        record() == NOT_CALLED

        when:
        instance.failure = null
        instance.answer = ConfirmResponse.newBuilder().addRequests(ConfirmedRequest.newBuilder().setClientId('tr_1')
                .setAnswer(Answer.newBuilder().setOutcome(Outcome.OUTCOME_MISSING))).build()
        ledger.confirm(asked)

        then:
        calls('Confirm') == [recorded: 0, refused: 0, missing: 1, error: 0, no_answer: 61]
    }

    def "only 3 of many calls at the same time test the ledger"() {
        given:
        instance.failure = Status.UNAVAILABLE
        20.times { record() }
        sleep(WAIT)
        instance.failure = null
        instance.received.clear()
        instance.gate = new CountDownLatch(1)

        when: "the 3 get their answer only after the other 9"
        def answers = (1..12).collect { CompletableFuture.supplyAsync({ record() }, { Thread.startVirtualThread(it) }) }
        new PollingConditions(timeout: 8).eventually { assert answers.count { it.done } == 9 }
        instance.gate.countDown()

        then:
        answers*.get().count(RECORDED) == 3
        answers*.get().count(NOT_CALLED) == 9
        instance.received.size() == 3
    }

    def "a test call that ends with an Error of Java does not count, and the next call is the test in its place"() {
        given:
        instance.failure = Status.UNAVAILABLE
        20.times { record() }
        instance.failure = null
        sleep(WAIT)
        ledger.crashes(true)

        when:
        def failures = (1..5).collect { failure { record() } }

        then:
        failures.every { it instanceof StackOverflowError }
        isOpen('writer')

        when:
        ledger.crashes(false)

        then:
        (1..5).every { record() == RECORDED }
        !isOpen('writer')
    }

    def "a failure from before the call says nothing about the ledger"() {
        given:
        instance.failure = Status.UNAVAILABLE
        20.times { failure { ledger.findBalances('acc_a') } }

        expect:
        (1..30).every { failure { ledger.findBalancesWithPosted(null) } instanceof NullPointerException }
        (1..20).every { failure { ledger.findBalancesWithPosted('acc_a') } instanceof LedgerUnavailableException }
        isOpen('posted_balance')
        instance.received.size() == 40
    }

    def "a read with #unknown is an answer that this app cannot read"() {
        given:
        instance.answer = answer

        expect:
        (1..20).every { failure { ledger."$read"('acc_a', *more) } instanceof LedgerReadFailedException }
        !isOpen('reader')
        calls(call) == [answered: 0, error: 20, no_answer: 0, breaker_open: 0]

        where:
        unknown              | read           | more | call           | answer
        'an unknown currency' | 'findBalances' | []   | 'FindBalances' | FindBalancesResponse.newBuilder().addBalances(Balance.newBuilder().setCurrency('XXX').setAmount('1.00')).build()
        'a time out of range' | 'findEntries'  | [0]  | 'FindEntries'  | FindEntriesResponse.newBuilder().addEntries(Entry.newBuilder().setTime(Timestamp.newBuilder().setSeconds(Long.MAX_VALUE)).setCredit('1.00').setCurrency('USD')).build()
    }

    def "a server at the address that speaks only HTTP/1 is no answer"() {
        given:
        def web = new ServerSocket(0)
        Thread.startVirtualThread {
            while (!web.closed) {
                web.accept().withCloseable { it.outputStream << 'HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n' }
            }
        }
        def caller = TestCaller.patient(web.localPort)

        expect:
        (1..20).every { failure { caller.findBalances('acc_a') } instanceof LedgerUnavailableException }

        cleanup:
        caller.close()
        web.close()
    }

    def "the app does not start with a #limit of #value"() {
        when:
        TestCaller.patient(instance.port, "--ledger.client.breaker.$limit=$value")

        then:
        def refused = thrown(Exception)
        Throwables.getRootCause(refused) instanceof BindValidationException

        where:
        limit             | value
        'calls'           | '0'
        'failure-percent' | '0'
        'failure-percent' | '101'
        'test-calls'      | '0'
        'writer-wait'     | '10ms'
        'writer-wait'     | '1h'
        'reader-wait'     | '10'
        'reader-wait'     | '1h'
        'reader-wait'     | ''
    }

    def "a breaker that opens drops the lost connection, so also a test call that is faster than the event finds none"() {
        given: "a connection to an instance that is gone"
        def gone = new FakeLedger()
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', gone.port).usePlaintext().build()
        gone.close()
        def breaker = new ServiceBreaker('ledger', 'writer', new BreakerConfig(2, 50, 1, Duration.ofMinutes(1)), { it }, new Metrics(new SimpleMeterRegistry()))
        breaker.reconnectBeforeTest(channel)
        channel.getState(true)
        new PollingConditions(timeout: 5).eventually { assert channel.getState(false) == ConnectivityState.TRANSIENT_FAILURE }

        when:
        2.times { failure { breaker.call { throw new IllegalStateException('no answer') } } }

        then:
        breaker.open
        new PollingConditions(timeout: 5).eventually { assert channel.getState(false) == ConnectivityState.IDLE }

        cleanup:
        channel.shutdownNow()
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
        Outcome.OUTCOME_REFUSED | Reason.REASON_INSUFFICIENT_FUNDS | new LedgerResult.Refused(LedgerResult.Reason.INSUFFICIENT_FUNDS) | 'refused'
        Outcome.OUTCOME_ERROR   | Reason.REASON_INVALID_REQUEST    | new LedgerResult.Error('REASON_INVALID_REQUEST')                    | 'error'
    }

    def "an open breaker of #open leaves the others closed"() {
        given:
        instance.failure = Status.RESOURCE_EXHAUSTED
        20.times { failure { ledger."$read"('acc_a') } }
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
        failure { ledger."$read"('acc_a') } instanceof LedgerUnavailableException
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
            failure { ledger.findEntries('acc_a', 0) }
        }
        instance.failure = null

        when:
        sleep(WAIT)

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
        (1..40).every { failure { ledger.findBalances('wrong') } instanceof LedgerReadFailedException }
        !isOpen('reader')
        calls('FindBalances') == [answered: 0, error: 40, no_answer: 0, breaker_open: 0]

        where:
        status << [Status.INVALID_ARGUMENT, Status.INTERNAL]
    }

    private static RecordResponse recorded() {
        RecordResponse.newBuilder().setAnswer(Answer.newBuilder().setOutcome(Outcome.OUTCOME_RECORDED)).build()
    }

    private LedgerResult record() {
        ledger.record('tr_1', BACK)
    }

    private boolean isOpen(String target) {
        ledger.metrics.get('ledger.breaker.open').tag('target', target).gauge().value() == 1
    }

    private Map<String, Integer> calls(String call) {
        ledger.metrics.get('ledger.calls').tag('call', call).counters().collectEntries { [it.id.getTag('result'), it.count() as int] }
    }

    private static Throwable failure(Closure call) {
        try {
            call()
            null
        } catch (Throwable thrown) {
            thrown
        }
    }

    private static boolean isRefused(Closure<?> call) {
        Object result = null
        def thrown = failure { result = call() }
        result == NOT_CALLED || thrown?.cause instanceof CallNotPermittedException
    }

    private static Logger logger() {
        LoggerFactory.getLogger(ServiceBreaker) as Logger
    }
}
