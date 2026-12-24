package com.example.ledger.apis.ledger;

import com.example.ledger.config.WriterSizes;
import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRequest;
import io.grpc.Status;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.protobuf.services.HealthStatusManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** The requests that wait to be saved. It is open only while this copy is the writer, and the health check says so. */
@Component
class LedgerQueue implements AutoCloseable {

    private static final Status NOT_THE_WRITER = Status.UNAVAILABLE.withDescription("This copy is not the writer");
    private static final Status FULL = Status.UNAVAILABLE.withDescription("Too many requests wait");

    private final BlockingQueue<WaitingRequest> waiting;
    private final int batchSize;
    private final HealthStatusManager health;
    private boolean isOpen;

    LedgerQueue(WriterSizes sizes, HealthStatusManager health) {
        waiting = new ArrayBlockingQueue<>(sizes.queueSize());
        batchSize = sizes.batchSize();
        this.health = health;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.NOT_SERVING);
    }

    synchronized LedgerQueue open() {
        isOpen = true;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.SERVING);
        return this;
    }

    synchronized CompletableFuture<LedgerAnswer> add(LedgerRequest request) {
        if (!isOpen) {
            return CompletableFuture.failedFuture(NOT_THE_WRITER.asRuntimeException());
        }
        WaitingRequest added = new WaitingRequest(request, new CompletableFuture<>());
        if (!waiting.offer(added)) {
            return CompletableFuture.failedFuture(FULL.asRuntimeException());
        }
        return added.answer();
    }

    /** Waits this long for the first one, and is empty when none came. */
    WaitingBatch takeBatch(Duration patience) throws InterruptedException {
        List<WaitingRequest> batch = new ArrayList<>();
        WaitingRequest first = waiting.poll(patience.toNanos(), TimeUnit.NANOSECONDS);
        if (first != null) {
            batch.add(first);
            waiting.drainTo(batch, batchSize - 1);
        }
        return new WaitingBatch(batch);
    }

    @Override
    public synchronized void close() {
        isOpen = false;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.NOT_SERVING);
        List<WaitingRequest> left = new ArrayList<>();
        waiting.drainTo(left);
        new WaitingBatch(left).fail(NOT_THE_WRITER);
    }
}
