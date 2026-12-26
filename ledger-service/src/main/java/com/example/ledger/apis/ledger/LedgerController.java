package com.example.ledger.apis.ledger;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.RecordResponse;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class LedgerController extends LedgerGrpc.LedgerImplBase {

    private final LedgerQueue queue;
    private final LedgerMetrics metrics;

    @Override
    public void record(RecordRequest request, StreamObserver<RecordResponse> response) {
        CompletableFuture.completedFuture(request)
                .thenApply(LedgerRequestMapper::toRequest)
                .thenCompose(queue::add)
                .whenComplete(new Reply(request.getRequestCase(), Context.current(), response, metrics));
    }
}
