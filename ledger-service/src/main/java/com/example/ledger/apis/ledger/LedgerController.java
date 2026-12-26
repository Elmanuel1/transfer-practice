package com.example.ledger.apis.ledger;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.RecordResponse;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class LedgerController extends LedgerGrpc.LedgerImplBase {

    private final LedgerQueue queue;
    private final LedgerMetrics metrics;

    // The writer only hands an answer over. So a slow caller or a slow console does not slow the saving.
    private final ExecutorService replies = Executors.newVirtualThreadPerTaskExecutor();

    @Override
    public void record(RecordRequest request, StreamObserver<RecordResponse> response) {
        CompletableFuture.completedFuture(request)
                .thenApply(LedgerRequestMapper::toRequest)
                .thenCompose(queue::add)
                .whenCompleteAsync(new Reply(request, Context.current(), response, metrics), replies);
    }

    /** Waits for the replies that are on their way. */
    @PreDestroy
    void close() {
        replies.close();
    }
}
