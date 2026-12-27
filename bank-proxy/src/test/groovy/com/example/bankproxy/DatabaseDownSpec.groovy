package com.example.bankproxy

import com.example.bank.generated.BankPaymentsGrpc
import com.example.bank.generated.FindRequest
import com.example.testbank.TestBankApplication
import com.zaxxer.hikari.HikariDataSource
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import spock.lang.Specification

import java.util.concurrent.CompletableFuture

class DatabaseDownSpec extends Specification {

    def "callers get an answer in time when the database says nothing, and can try again"() {
        given:
        def silent = new ServerSocket(0, 50, InetAddress.getByName('127.0.0.1'))
        def app = new SpringApplicationBuilder(TestBankApplication).run('--spring.datasource.hikari.initialization-fail-timeout=-1',
                "--spring.datasource.url=${BankDatabase.url(silent.localPort)}")
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()
        def proxy = BankPaymentsGrpc.newBlockingStub(channel)

        when:
        def started = System.nanoTime()
        def calls = (1..12).collect {
            CompletableFuture.supplyAsync({
                try {
                    proxy.find(FindRequest.newBuilder().addPaymentIds('1').build())
                    Status.OK
                } catch (StatusRuntimeException failed) {
                    failed.status
                }
            }, { Thread.startVirtualThread(it) })
        }*.get()

        then:
        calls*.code.unique() == [Status.Code.UNAVAILABLE]
        calls*.description.unique() == ['The database did not answer']
        System.nanoTime() - started < 5_000_000_000
        app.getBean(HikariDataSource).maximumPoolSize == 10

        cleanup:
        channel?.shutdownNow()
        app?.close()
        silent?.close()
    }
}
