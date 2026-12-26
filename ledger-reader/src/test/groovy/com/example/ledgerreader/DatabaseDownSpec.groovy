package com.example.ledgerreader

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.generated.FindBalancesRequest
import com.example.ledger.generated.LedgerReaderGrpc
import com.example.ledgerreader.exception.DatabaseUrlException
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.slf4j.LoggerFactory
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import org.springframework.core.NestedExceptionUtils
import spock.lang.Specification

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

    def "the app does not start with a password before the name of the server"() {
        when:
        new SpringApplicationBuilder(LedgerReaderApplication)
                .run('--spring.datasource.url=jdbc:postgresql://ledger_reader:not-for-the-log@127.0.0.1:1/ledger')

        then:
        def refused = thrown(Exception)
        NestedExceptionUtils.getRootCause(refused) instanceof DatabaseUrlException
        !refused.message.contains('not-for-the-log')
    }
}
