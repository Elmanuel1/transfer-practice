package com.example.ledger.apis.ledger;

import com.example.ledger.config.WriterSizes;
import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRequest;
import io.grpc.Context;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.protobuf.services.HealthStatusManager;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** The requests that wait to be saved. It is open only while this instance is the writer, and the health check says so. */
@Component
class LedgerQueue implements AutoCloseable {

    private final BlockingQueue<PendingRequest> pending;
    private final int batchSize;
    private final HealthStatusManager health;
    private final LedgerMetrics metrics;
    private volatile boolean isOpen;

    LedgerQueue(WriterSizes sizes, HealthStatusManager health, LedgerMetrics metrics) {
        pending = new ArrayBlockingQueue<>(sizes.queueSize());
        batchSize = sizes.batchSize();
        this.health = health;
        this.metrics = metrics;
        metrics.watchQueue(pending::size, () -> isOpen);
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.NOT_SERVING);
    }

    synchronized LedgerQueue open() {
        isOpen = true;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.SERVING);
        return this;
    }

    synchronized CompletableFuture<LedgerAnswer> add(LedgerRequest request) {
        if (!isOpen) {
            return CompletableFuture.failedFuture(new UnansweredException(UnansweredReason.NOT_THE_WRITER));
        }
        PendingRequest added = new PendingRequest(request, new CompletableFuture<>(), Context.current(), Timer.start());
        if (!pending.offer(added)) {
            return CompletableFuture.failedFuture(new UnansweredException(UnansweredReason.QUEUE_FULL));
        }
        return added.answer();
    }

    /** Takes the requests that wait, up to the size of a batch. Empty when none came before the timeout. */
    RequestBatch poll(Duration timeout) throws InterruptedException {
        List<PendingRequest> batch = new ArrayList<>();
        PendingRequest first = pending.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
        if (first != null) {
            batch.add(first);
            pending.drainTo(batch, batchSize - 1);
        }
        batch.forEach(request -> metrics.leftQueue(request.waited()));
        return new RequestBatch(batch);
    }

    @Override
    public synchronized void close() {
        isOpen = false;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.NOT_SERVING);
        List<PendingRequest> left = new ArrayList<>();
        pending.drainTo(left);
        new RequestBatch(left).fail(UnansweredReason.NOT_THE_WRITER);
    }
}
