package com.example.ledgerreader

import com.example.ledger.LedgerDatabase
import com.example.ledger.LedgerServiceApplication
import com.example.ledger.generated.*
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.health.v1.HealthGrpc
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import spock.util.concurrent.PollingConditions

/** The app that writes, so the tests read what it really records. */
class TestLedger implements AutoCloseable {

    private final ConfigurableApplicationContext context
    private final ManagedChannel channel

    TestLedger() {
        // Both apps have an application.properties, and the class path gives the one of the reader.
        context = new SpringApplicationBuilder(LedgerServiceApplication).run(
                '--spring.config.location=file:ledger-service/src/main/resources/application.properties',
                "--spring.datasource.url=${LedgerDatabase.url()}",
                '--spring.grpc.server.port=0',
                '--management.otlp.metrics.export.enabled=false')
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', context.getBean(GrpcServerLifecycle).port).usePlaintext().build()
        def service = HealthCheckRequest.newBuilder().setService(LedgerGrpc.SERVICE_NAME).build()
        new PollingConditions(timeout: 10, delay: 0.05).eventually {
            assert HealthGrpc.newBlockingStub(channel).check(service).status == ServingStatus.SERVING
        }
    }

    /** Such as record('tr_1', pay: payment) or record('tr_1', return: Return.defaultInstance). */
    void record(Map<String, Object> asked, String transfer) {
        def request = RecordRequest.newBuilder().setProduct('TRANSFER').setClientId(transfer)
        asked.each { name, value -> request."$name" = value }
        assert LedgerGrpc.newBlockingStub(channel).record(request.build()).answer.outcome == Outcome.OUTCOME_RECORDED
    }

    @Override
    void close() {
        channel.shutdownNow()
        context.close()
    }
}
