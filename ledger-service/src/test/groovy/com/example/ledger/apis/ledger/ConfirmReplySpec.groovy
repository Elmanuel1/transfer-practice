package com.example.ledger.apis.ledger

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import com.example.ledger.LogCapture
import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.UnansweredException
import com.example.ledger.exception.UnansweredException.UnansweredReason
import com.example.ledger.generated.ConfirmResponse
import com.example.ledger.generated.Outcome
import com.example.ledger.generated.RecordRequest
import com.example.ledger.generated.Send
import com.example.ledger.models.ledger.LedgerResult
import com.example.ledger.models.ledger.RefusalReason
import com.example.transfers.config.Metrics
import io.grpc.Context
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.stub.StreamObserver
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.slf4j.LoggerFactory
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

class ConfirmReplySpec extends Specification {

    static final LedgerResult RECORDED = new LedgerResult.Recorded()
    static final LedgerResult MISSING = new LedgerResult.Missing()
    static final LedgerResult CLOSED = new LedgerResult.Refused(RefusalReason.CLOSED)
    static final Throwable NOT_SAVED = new CompletionException(new UnansweredException(UnansweredReason.NOT_SAVED))
    static final Throwable WRONG = new CompletionException(new InvalidLedgerRequestException(InvalidLedgerRequestException.Field.AMOUNT, 'x'))

    def registry = new SimpleMeterRegistry()
    def call = Context.ROOT.withCancellation()
    StreamObserver<ConfirmResponse> response = Mock()

    @AutoCleanup
    LogCapture log = new LogCapture()

    // An app that started before this test can have changed it.
    def ledgerLog = LoggerFactory.getLogger('com.example.ledger') as Logger
    def levelBefore = ledgerLog.level

    def setup() {
        ledgerLog.level = Level.DEBUG
    }

    def cleanup() {
        ledgerLog.level = levelBefore
    }

    def "a request without an answer does not hide the answers of the others"() {
        when:
        reply(RECORDED, NOT_SAVED, MISSING, WRONG)

        then:
        1 * response.onNext({ ConfirmResponse sent ->
            sent.requestsList*.clientId == ['tr_0', 'tr_1', 'tr_2', 'tr_3'] &&
                    sent.requestsList*.answer*.outcome == [Outcome.OUTCOME_RECORDED, Outcome.OUTCOME_UNSPECIFIED, Outcome.OUTCOME_MISSING, Outcome.OUTCOME_ERROR]
        })
        1 * response.onCompleted()
        0 * response.onError(_)
        counted('ledger.requests')*.outcome as Set == ['recorded', 'missing', 'error'] as Set
        counted('ledger.requests')*.call as Set == ['Confirm'] as Set
        counted('ledger.requests.unanswered') == [[reason: 'not_saved']]
    }

    def "a caller whose answers cannot be sent gets a failed call, and the log still says what was closed"() {
        when:
        reply(CLOSED)

        then:
        1 * response.onNext({ it.requestsCount == 1 }) >> { throw new OutOfMemoryError('on purpose') }
        1 * response.onError({ StatusRuntimeException failed -> failed.status.code == Status.Code.UNAVAILABLE })
        counted('ledger.requests') == []
        counted('ledger.requests.unanswered') == [[reason: 'failed']]
        log.about('tr_0')*.formattedMessage == ['Refused SEND of tr_0, because of CLOSED']
        log.of(Level.ERROR)*.formattedMessage == ['The answers of a call to confirm were not sent']
    }

    def "a request without an answer is counted as #reason, and is a line at the level #level"() {
        when:
        reply(failure)

        then:
        counted('ledger.requests.unanswered') == [[reason: reason]]
        counted('ledger.requests') == []
        log.about('tr_0')*.level == [level]

        where:
        failure                                                                               | reason           | level
        new CompletionException(new UnansweredException(UnansweredReason.NOT_THE_WRITER))      | 'not_the_writer' | Level.DEBUG
        new CompletionException(new UnansweredException(UnansweredReason.QUEUE_FULL))          | 'queue_full'     | Level.DEBUG
        new CompletionException(new IllegalStateException('on purpose'))                       | 'failed'         | Level.ERROR
        new LedgerResult.Unanswered(new StackOverflowError())                                  | 'failed'         | Level.ERROR
    }

    def "a caller that has gone is counted, #what"() {
        given:
        call.cancel(null)
        response.onNext(_) >> { if (breaks) { throw new IllegalStateException('on purpose') } }

        when:
        reply(answer)

        then:
        counted('ledger.requests.unanswered') == [[reason: 'caller_gone']]
        counted('ledger.requests').size() == answered

        where:
        what                              | answer    | breaks | answered
        'also when its request was closed'| CLOSED    | false  | 1
        'and a missing answer only once'  | NOT_SAVED | false  | 0
        'also when nothing can be sent'   | CLOSED    | true   | 0
    }

    /** Each one is an answer, or why there is none. */
    private void reply(Object... results) {
        def all = results.toList().withIndex().collect { result, index ->
            def request = RecordRequest.newBuilder().setClientId("tr_$index").setSend(Send.defaultInstance).build()
            new ConfirmReply.Asked(request, result instanceof Throwable ? CompletableFuture.failedFuture(result) : CompletableFuture.completedFuture(result))
        }
        new ConfirmReply(all, call, response, new LedgerMetrics(new Metrics(registry))).accept(null, null)
    }

    /** The tags of the counters with this name that counted once. */
    private List<Map<String, String>> counted(String name) {
        registry.find(name).counters().findAll { it.count() == 1 }.collect { it.id.tags.collectEntries { [it.key, it.value] } }
    }
}
