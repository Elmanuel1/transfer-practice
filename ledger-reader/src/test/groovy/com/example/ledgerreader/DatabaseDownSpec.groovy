package com.example.ledgerreader

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.LedgerDatabase
import com.example.ledger.generated.FindBalancesRequest
import com.example.ledger.generated.LedgerReaderGrpc
import com.example.ledgerreader.exception.DatabaseSettingsException
import com.example.transfers.exception.DatabaseUrlException
import com.example.transfers.database.PostgresServer
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.slf4j.LoggerFactory
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.core.NestedExceptionUtils
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import spock.lang.Specification

import java.util.concurrent.CompletableFuture

class DatabaseDownSpec extends Specification {

    def "a read fails with an error that says so, and the password is not in the log"() {
        given:
        def app = new SpringApplicationBuilder(LedgerReaderApplication)
                .run('--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/ledger?user=ledger_reader&password=not-for-the-log')
        def log = new ListAppender<ILoggingEvent>()
        def root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        log.start()
        root.addAppender(log)
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()

        when:
        LedgerReaderGrpc.newBlockingStub(channel).findBalances(FindBalancesRequest.newBuilder().setAccountId('acc_1').build())

        then:
        def failed = thrown(StatusRuntimeException)
        failed.status.code == Status.Code.UNAVAILABLE
        failed.status.description == 'The database did not answer'
        def lines = log.list.collect { it.formattedMessage + (it.throwableProxy ? ThrowableProxyUtil.asString(it.throwableProxy) : '') }
        lines.any { it.startsWith('The database did not answer a read') }
        !lines.any { it.contains('not-for-the-log') }

        cleanup:
        root.detachAppender(log)
        channel.shutdownNow()
        app.close()
    }

    def "a database that refuses the login is an error, because a person must fix it: #problem"() {
        given:
        def app = new SpringApplicationBuilder(LedgerReaderApplication)
                .run("--spring.datasource.url=${LedgerDatabase.readerUrl().replace(part, wrong)}")
        def log = new ListAppender<ILoggingEvent>()
        def reader = LoggerFactory.getLogger('com.example.ledgerreader') as Logger
        log.start()
        reader.addAppender(log)
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()

        when:
        LedgerReaderGrpc.newBlockingStub(channel).findBalances(FindBalancesRequest.newBuilder().setAccountId('acc_1').build())

        then:
        def failed = thrown(StatusRuntimeException)
        failed.status.code == Status.Code.INTERNAL
        log.list*.level == [Level.ERROR]

        cleanup:
        reader?.detachAppender(log)
        channel?.shutdownNow()
        app?.close()

        where:
        problem            | part                 | wrong
        'unknown user'     | 'user=ledger_reader' | 'user=nobody'
        'unknown database' | '?'                  | '_that_is_missing?'
        'no password'      | 'user=ledger_reader' | "user=$PostgresServer.USER_WITH_PASSWORD"
        'wrong password'   | 'user=ledger_reader' | "user=$PostgresServer.USER_WITH_PASSWORD&password=wrong"
    }

    def "callers do not wait for each other when the database accepts a connection and says nothing"() {
        given:
        def silent = new ServerSocket(0, 50, InetAddress.getByName('127.0.0.1'))
        def app = new SpringApplicationBuilder(LedgerReaderApplication)
                .run("--spring.datasource.url=jdbc:postgresql://127.0.0.1:$silent.localPort/ledger")
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', app.getBean(GrpcServerLifecycle).port).usePlaintext().build()
        def reader = LedgerReaderGrpc.newBlockingStub(channel)

        when:
        def started = System.nanoTime()
        def calls = (1..6).collect {
            CompletableFuture.supplyAsync {
                try {
                    reader.findBalances(FindBalancesRequest.newBuilder().setAccountId('acc_1').build())
                    Status.Code.OK
                } catch (StatusRuntimeException failed) {
                    failed.status.code
                }
            }
        }

        then:
        calls*.get() == [Status.Code.UNAVAILABLE] * 6
        System.nanoTime() - started < 5_000_000_000

        cleanup:
        channel?.shutdownNow()
        app?.close()
        silent?.close()
    }

    def "the app does not start when #problem, and does not show the URL"() {
        when:
        new SpringApplicationBuilder(LedgerReaderApplication).run("--spring.datasource.url=jdbc:postgresql:$url", "--ledger.reader.posted-reads=$postedReads")

        then:
        def refused = thrown(Exception)
        def cause = NestedExceptionUtils.getRootCause(refused)
        cause.class in [DatabaseUrlException, DatabaseSettingsException]
        cause.message.contains(problem)
        !refused.message.contains('not-for-the-log')

        where:
        url                                                  | postedReads || problem
        '//ledger_reader:not-for-the-log@127.0.0.1:1/ledger' | 2           || 'cannot read the URL'
        '//ledger_reader:not-for/the-log@127.0.0.1:1/ledger' | 2           || 'cannot read the URL'
        'ledger_reader:not-for-the-log@127.0.0.1/ledger'     | 2           || 'cannot read the URL'
        '//ledger_reader%3Anot-for-the-log%40127.0.0.1:1/ledger' | 2       || 'cannot read the URL'
        '//127.0.0.1:1/ledger_reader%3Anot-for-the-log%40ledger' | 2       || 'cannot read the URL'
        '//ledger_reader:not-for-the-log@127.0.0.1:1/ledger\n' | 2         || 'cannot read the URL'
        '//127.0.0.1:1/ledger?PGHOST=x:not-for-the-log@host' | 2           || 'cannot read the URL'
        '//127.0.0.1:1/ledger:not-for-the-log?@ledger'       | 2           || 'cannot read the URL'
        '//127.0.0.1:54x2/ledger'                            | 2           || 'cannot read the URL'
        '//127.0.0.1:1/ledger?socketTimeout=0'               | 2           || 'changes settings'
        '//127.0.0.1:1/ledger?logServerErrorDetail=true'     | 2           || 'changes settings'
        '//127.0.0.1:1/ledger?options=-c%20work_mem=64MB'    | 2           || 'changes settings'
        '//127.0.0.1:1/ledger'                               | 5           || 'posted-reads must be lower'
    }
}
