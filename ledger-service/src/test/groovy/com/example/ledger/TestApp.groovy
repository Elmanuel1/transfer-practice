package com.example.ledger

import com.example.ledger.apis.ledger.QueueLength
import com.example.ledger.generated.*
import com.google.common.util.concurrent.ListenableFuture
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.health.v1.HealthGrpc
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle

/** One instance of the app, and a client that calls it. */
class TestApp implements AutoCloseable {

    final ConfigurableApplicationContext context
    final ManagedChannel channel

    TestApp(String url, List<String> settings = [], Class<?>... extra) {
        context = new SpringApplicationBuilder(LedgerServiceApplication).sources(extra)
                .run("--spring.datasource.url=$url", *settings)
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', context.getBean(GrpcServerLifecycle).port).usePlaintext().build()
    }

    Answer record(RecordRequest request) {
        LedgerGrpc.newBlockingStub(channel).record(request).answer
    }

    Answer confirm(RecordRequest request) {
        def asked = ConfirmRequest.newBuilder().addRequests(RequestToConfirm.newBuilder().setRequest(request)).build()
        LedgerGrpc.newBlockingStub(channel).confirm(asked).requestsList.first().answer
    }

    ListenableFuture<RecordResponse> later(RecordRequest request) {
        LedgerGrpc.newFutureStub(channel).record(request)
    }

    ServingStatus status(String service = LedgerGrpc.SERVICE_NAME) {
        HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.newBuilder().setService(service).build()).status
    }

    int writerActive() {
        context.getBean(MeterRegistry).get('ledger.writer.active').gauge().value() as int
    }

    int waiting() {
        QueueLength.of(context)
    }

    /** Those in the queue whose caller has gone, and the writer knows it. */
    int cancelled() {
        QueueLength.cancelled(context)
    }

    @Override
    void close() {
        channel.shutdownNow()
        context.close()
    }
}
