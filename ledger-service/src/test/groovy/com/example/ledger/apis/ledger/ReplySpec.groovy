package com.example.ledger.apis.ledger

import com.example.ledger.generated.RecordResponse
import com.example.ledger.models.ledger.LedgerAnswer
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.stub.StreamObserver
import spock.lang.Specification

class ReplySpec extends Specification {

    def "a caller whose answer cannot be built gets a failed call, and does not wait"() {
        given:
        StreamObserver<RecordResponse> response = Mock()

        when:
        new Reply(response).accept(new LedgerAnswer.Recorded(), null)

        then:
        1 * response.onNext(_) >> { throw new OutOfMemoryError('on purpose') }
        1 * response.onError({ StatusRuntimeException failed -> failed.status.code == Status.Code.UNAVAILABLE })
    }
}
