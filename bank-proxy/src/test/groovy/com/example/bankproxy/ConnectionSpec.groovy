package com.example.bankproxy

import com.example.bank.generated.FindRequest
import com.example.testbank.TestBankApplication
import io.grpc.ConnectivityState
import io.grpc.ManagedChannelBuilder
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.grpc.server.autoconfigure.GrpcServerProperties
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import spock.util.concurrent.PollingConditions

import java.time.Duration

// The second test starts an app of its own, because its connections have to end after 1 second and not after 5 minutes.
class ConnectionSpec extends ProxySpecification {

    @Autowired
    GrpcServerProperties server

    def "a connection ends after 5 minutes, and an open call then has 10 seconds more"() {
        expect:
        server.keepalive.connection.maxAge == Duration.ofMinutes(5)
        server.keepalive.connection.gracePeriod == Duration.ofSeconds(10)
    }

    def "a connection that is too old ends, and the next call opens another one"() {
        given:
        def app = new SpringApplicationBuilder(TestBankApplication).run(
                "--spring.datasource.url=${BankDatabase.url()}", '--management.otlp.metrics.export.enabled=false',
                '--spring.grpc.server.keepalive.connection.max-age=1s')
        def caller = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()
        def ask = { TestCaller.of(caller).find(FindRequest.newBuilder().addPaymentIds(id).build()).paymentsCount == 1 }

        expect:
        ask()
        caller.getState(false) == ConnectivityState.READY

        and: "nobody calls"
        new PollingConditions(timeout: 5, delay: 0.05).eventually { assert caller.getState(false) == ConnectivityState.IDLE }

        and:
        ask()
        caller.getState(false) == ConnectivityState.READY

        cleanup:
        caller?.shutdownNow()
        app?.close()
    }
}
