package com.example.ledger.apis.ledger;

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

/** The requests that wait for the writer. It takes them only while this copy is the writer, and the health check says so. */
@Component
class LedgerQueue {

    record Waiting(LedgerRequest request, CompletableFuture<LedgerAnswer> answer) {

        /** Does nothing when the caller has its answer already. */
        void fail(Status status) {
            answer.completeExceptionally(status.asRuntimeException());
        }
    }

    /** Closing it fails all that wait, and each new one. */
    interface Open extends AutoCloseable {
        @Override
        void close();
    }

    static final int CAPACITY = 10_000;
    private static final int GROUP = 500;
    private static final Status NOT_THE_WRITER = Status.UNAVAILABLE.withDescription("This copy is not the writer");
    private static final Status FULL = Status.UNAVAILABLE.withDescription("Too many requests wait");

    private final BlockingQueue<Waiting> waiting = new ArrayBlockingQueue<>(CAPACITY);
    private final HealthStatusManager health;
    private volatile boolean isOpen;

    LedgerQueue(HealthStatusManager health) {
        this.health = health;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.NOT_SERVING);
    }

    CompletableFuture<LedgerAnswer> add(LedgerRequest request) {
        Waiting added = new Waiting(request, new CompletableFuture<>());
        if (!isOpen) {
            added.fail(NOT_THE_WRITER);
            return added.answer();
        }
        if (!waiting.offer(added)) {
            added.fail(FULL);
        }
        // Looks again after it has joined: the queue may have been closed and emptied just before.
        if (!isOpen) {
            waiting.remove(added);
            added.fail(NOT_THE_WRITER);
        }
        return added.answer();
    }

    Open open() {
        isOpen = true;
        health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.SERVING);
        return () -> {
            isOpen = false;
            health.setStatus(LedgerGrpc.SERVICE_NAME, ServingStatus.NOT_SERVING);
            List<Waiting> left = new ArrayList<>();
            waiting.drainTo(left);
            left.forEach(one -> one.fail(NOT_THE_WRITER));
        };
    }

    /** Waits this long for the first one, and is empty when none came. */
    WaitingGroup takeGroup(Duration patience) throws InterruptedException {
        Waiting first = waiting.poll(patience.toNanos(), TimeUnit.NANOSECONDS);
        if (first == null) {
            return new WaitingGroup(List.of());
        }
        List<Waiting> group = new ArrayList<>(List.of(first));
        waiting.drainTo(group, GROUP - 1);
        return new WaitingGroup(group);
    }
}
