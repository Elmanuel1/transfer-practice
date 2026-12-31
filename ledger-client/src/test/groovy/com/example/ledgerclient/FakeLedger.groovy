package com.example.ledgerclient

import com.example.ledger.generated.*
import com.google.protobuf.Message
import io.grpc.Attributes
import io.grpc.Server
import io.grpc.ServerTransportFilter
import io.grpc.Status
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.netty.NettyServerBuilder
import io.grpc.protobuf.services.HealthStatusManager
import io.grpc.stub.StreamObserver

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** One instance of the ledger. It writes and reads, and answers with whatever the test says. */
class FakeLedger implements AutoCloseable {

    final List<Message> received = [].asSynchronized()
    volatile Message answer = RecordResponse.newBuilder().setAnswer(Answer.newBuilder().setOutcome(Outcome.OUTCOME_RECORDED)).build()
    volatile Status failure
    volatile Duration delay = Duration.ZERO
    /** Every call waits for it. */
    volatile CountDownLatch gate = new CountDownLatch(0)

    final AtomicInteger opened = new AtomicInteger()
    final AtomicInteger closed = new AtomicInteger()
    private final HealthStatusManager health = new HealthStatusManager()
    private final Server server

    FakeLedger(boolean writer = true, int port = 0) {
        writes(writer)
        server = NettyServerBuilder.forAddress(new InetSocketAddress('127.0.0.1', port))
                .permitKeepAliveTime(5, TimeUnit.SECONDS)
                .permitKeepAliveWithoutCalls(true)
                .addTransportFilter(new ServerTransportFilter() {
                    @Override
                    Attributes transportReady(Attributes connection) {
                        opened.incrementAndGet()
                        connection
                    }

                    @Override
                    void transportTerminated(Attributes connection) {
                        closed.incrementAndGet()
                    }
                })
                .addService(health.healthService)
                .addService(new LedgerGrpc.LedgerImplBase() {
                    @Override
                    void record(RecordRequest request, StreamObserver<RecordResponse> caller) {
                        reply(request, caller)
                    }

                    @Override
                    void confirm(ConfirmRequest request, StreamObserver<ConfirmResponse> caller) {
                        reply(request, caller)
                    }
                })
                .addService(new LedgerReaderGrpc.LedgerReaderImplBase() {
                    @Override
                    void findBalances(FindBalancesRequest request, StreamObserver<FindBalancesResponse> caller) {
                        reply(request, caller)
                    }

                    @Override
                    void findEntries(FindEntriesRequest request, StreamObserver<FindEntriesResponse> caller) {
                        reply(request, caller)
                    }
                })
                .build()
                .start()
    }

    int getPort() {
        server.port
    }

    void writes(boolean writes) {
        health.setStatus('ledger.v1.Ledger', writes ? ServingStatus.SERVING : ServingStatus.NOT_SERVING)
    }

    private void reply(Message request, StreamObserver caller) {
        sleep(delay.toMillis())
        received << request
        gate.await()
        if (failure != null) {
            caller.onError(failure.asRuntimeException())
            return
        }
        caller.onNext(answer)
        caller.onCompleted()
    }

    @Override
    void close() {
        server.shutdownNow().awaitTermination()
    }
}
