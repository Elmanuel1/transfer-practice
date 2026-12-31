package com.example.bankproxy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.bank.generated.FindRequest
import com.example.testbank.TestBankApplication
import com.example.transfers.exception.DatabaseUrlException
import com.zaxxer.hikari.HikariDataSource
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.slf4j.LoggerFactory
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.core.NestedExceptionUtils
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import spock.lang.Specification

import java.util.concurrent.CompletableFuture

// Each case starts an app of its own, because it needs a database that does not work.
class DatabaseDownSpec extends Specification {

    def "callers get an answer in time when the database says nothing, and can try again"() {
        given:
        def silent = new ServerSocket(0, 50, InetAddress.getByName('127.0.0.1'))
        def app = new SpringApplicationBuilder(TestBankApplication).run(
                "--spring.datasource.url=${BankDatabase.url(silent.localPort)}")
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()
        def proxy = TestCaller.of(channel)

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
        calls*.description.unique() == ['The call failed, try again']
        System.nanoTime() - started < 5_000_000_000
        app.getBean(HikariDataSource).maximumPoolSize == 10

        cleanup:
        channel?.shutdownNow()
        app?.close()
        silent?.close()
    }

    def "the app does not start when the URL of the database #problem, and does not show the URL"() {
        when:
        new SpringApplicationBuilder(TestBankApplication).run("--spring.datasource.url=jdbc:postgresql:$url")

        then:
        def refused = thrown(Exception)
        def cause = NestedExceptionUtils.getRootCause(refused)
        cause instanceof DatabaseUrlException
        cause.message.contains(problem)
        !refused.message.contains('not-for-the-log')

        where:
        url                                        || problem
        '//proxy:not-for-the-log@127.0.0.1:1/bank' || 'cannot read the URL'
        '//127.0.0.1:1/bank?socketTimeout=0'       || '[socketTimeout]'
    }

    def "a database that refuses the login is a warning in the log, and callers can try again"() {
        given:
        def app = new SpringApplicationBuilder(TestBankApplication).run(
                "--spring.datasource.url=${BankDatabase.url().replace("user=$BankDatabase.APP", 'user=nobody')}")
        def log = new ListAppender<ILoggingEvent>()
        def proxy = LoggerFactory.getLogger('com.example.bankproxy') as Logger
        log.start()
        proxy.addAppender(log)
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()

        when:
        TestCaller.of(channel).find(FindRequest.newBuilder().addPaymentIds('1').build())

        then:
        def failed = thrown(StatusRuntimeException)
        failed.status.code == Status.Code.UNAVAILABLE
        new ArrayList<>(log.list)*.level.unique() == [Level.WARN]
        new ArrayList<>(log.list)*.formattedMessage.count { it == 'A call failed' } == 1

        cleanup:
        proxy?.detachAppender(log)
        channel?.shutdownNow()
        app?.close()
    }
}
