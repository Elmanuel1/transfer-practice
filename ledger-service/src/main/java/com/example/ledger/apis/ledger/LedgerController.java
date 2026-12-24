package com.example.ledger.apis.ledger;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.RecordResponse;
import com.example.ledger.services.ledger.LedgerService;
import io.grpc.stub.StreamObserver;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class LedgerController extends LedgerGrpc.LedgerImplBase {

    private final LedgerService ledger;

    @Override
    public void record(RecordRequest request, StreamObserver<RecordResponse> response) {
        response.onNext(RecordResponse.newBuilder()
                .setAnswer(AnswerMapper.answerOf(() -> ledger.recordAll(List.of(LedgerRequestMapper.toRequest(request)))))
                .build());
        response.onCompleted();
    }
}
