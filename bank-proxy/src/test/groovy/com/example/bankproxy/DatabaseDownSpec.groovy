package com.example.bankproxy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.bank.generated.BankPaymentsGrpc
import com.example.bank.generated.FindRequest
import com.example.testbank.TestBankApplication
import com.example.transfers.database.PostgresServer
import com.zaxxer.hikari.HikariDataSource
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.slf4j.LoggerFactory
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

    def "a database that refuses the login is an error, because a person must fix it: #problem"() {
        given:
        def app = new SpringApplicationBuilder(TestBankApplication).run('--spring.datasource.hikari.initialization-fail-timeout=-1',
                "--spring.datasource.url=${BankDatabase.url().replace(part, wrong)}")
        def log = new ListAppender<ILoggingEvent>()
        def proxy = LoggerFactory.getLogger('com.example.bankproxy') as Logger
        log.start()
        proxy.addAppender(log)
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()

        when:
        BankPaymentsGrpc.newBlockingStub(channel).find(FindRequest.newBuilder().addPaymentIds('1').build())

        then:
        def failed = thrown(StatusRuntimeException)
        failed.status.code == Status.Code.INTERNAL
        log.list*.level == [Level.ERROR]

        cleanup:
        proxy?.detachAppender(log)
        channel?.shutdownNow()
        app?.close()

        where:
        problem            | part                    | wrong
        'unknown user'     | "user=$BankDatabase.APP" | 'user=nobody'
        'unknown database' | '?'                     | '_that_is_missing?'
        'wrong password'   | "user=$BankDatabase.APP" | "user=$PostgresServer.USER_WITH_PASSWORD&password=wrong"
    }
}
