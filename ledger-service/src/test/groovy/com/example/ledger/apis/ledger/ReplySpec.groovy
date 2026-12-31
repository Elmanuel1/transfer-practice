package com.example.ledger.apis.ledger

import com.example.ledger.LogCapture
import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.UnansweredException
import com.example.ledger.exception.UnansweredException.UnansweredReason
import com.example.ledger.generated.RecordRequest
import com.example.ledger.generated.RecordResponse
import com.example.ledger.generated.Send
import com.example.ledger.models.ledger.LedgerResult
import com.example.ledger.models.ledger.RefusalReason
import com.example.transfers.config.Metrics
import io.grpc.Context
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.stub.StreamObserver
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.util.concurrent.CompletionException

class ReplySpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def call = Context.ROOT.withCancellation()
    StreamObserver<RecordResponse> response = Mock()
    def reply = new Reply(RecordRequest.newBuilder().setSend(Send.defaultInstance).build(), call, response, new LedgerMetrics(new Metrics(registry)))

    def "a caller whose answer cannot be built gets a failed call, and does not wait"() {
        when:
        reply.accept(new LedgerResult.Recorded(), null)

        then:
        1 * response.onNext(_) >> { throw new OutOfMemoryError('on purpose') }
        1 * response.onError({ StatusRuntimeException failed -> failed.status.code == Status.Code.UNAVAILABLE })
        counted('ledger.requests.unanswered') == [[reason: 'failed']]
        counted('ledger.requests') == []
    }

    def "the log says what was recorded, also when the answer did not reach the caller"() {
        given:
        def log = new LogCapture()
        response.onNext(_) >> { throw new IllegalStateException('on purpose') }

        when:
        reply.accept(new LedgerResult.Recorded(), null)

        then:
        log.all.count { it.formattedMessage.startsWith('Recorded SEND') } == 1

        cleanup:
        log?.close()
    }

    def "a call that cannot even be failed the first time is counted once"() {
        when:
        reply.accept(null, new CompletionException(new UnansweredException(UnansweredReason.QUEUE_FULL)))

        then:
        2 * response.onError({ StatusRuntimeException failed -> failed.status.code == Status.Code.UNAVAILABLE }) >> { throw new IllegalStateException('on purpose') } >> {}
        counted('ledger.requests.unanswered') == [[reason: 'failed']]
    }

    def "an answer is counted as #outcome, because of #reason"() {
        when:
        reply.accept(answer, null)

        then:
        counted('ledger.requests') == [[call: 'Record', request: 'send', outcome: outcome, reason: reason]]
        counted('ledger.requests.unanswered') == []

        where:
        answer                                                                                                     | outcome    | reason
        new LedgerResult.Recorded()                                                                                | 'recorded' | 'none'
        new LedgerResult.Refused(RefusalReason.INSUFFICIENT_FUNDS)                                                 | 'refused'  | 'insufficient_funds'
        new LedgerResult.WrongRequest(new InvalidLedgerRequestException(InvalidLedgerRequestException.Field.AMOUNT, 'x')) | 'error'    | 'invalid_request'
    }

    def "a call without an answer is counted as #reason"() {
        when:
        reply.accept(null, new CompletionException(cause))

        then:
        counted('ledger.requests.unanswered') == [[reason: reason]]
        counted('ledger.requests') == []

        where:
        cause                                                        | reason
        new UnansweredException(UnansweredReason.NOT_THE_WRITER)     | 'not_the_writer'
        new UnansweredException(UnansweredReason.QUEUE_FULL)         | 'queue_full'
        new UnansweredException(UnansweredReason.NOT_SAVED)          | 'not_saved'
        new IllegalStateException('on purpose')                      | 'failed'
    }

    def "a caller that has gone is counted, also when its request was recorded"() {
        given:
        call.cancel(null)

        when:
        reply.accept(answer, failure)

        then:
        counted('ledger.requests.unanswered') == [[reason: 'caller_gone']]
        counted('ledger.requests').size() == recorded

        where:
        answer                      | failure                                                                           | recorded
        new LedgerResult.Recorded() | null                                                                              | 1
        null                        | new CompletionException(new UnansweredException(UnansweredReason.NOT_SAVED))       | 0
    }

    /** The tags of the counters with this name that counted once. */
    private List<Map<String, String>> counted(String name) {
        registry.find(name).counters().findAll { it.count() == 1 }.collect { it.id.tags.collectEntries { [it.key, it.value] } }
    }
}
