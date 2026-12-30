package com.example.fictionalbankproxy

import com.example.bank.generated.BankPaymentsGrpc
import com.example.bankproxy.BankDatabase
import com.example.bankproxy.TestCaller
import com.example.fictionalbank.FictionalBank
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle

/** One instance of the app. The tests start and stop it themselves, because a second one would take payments from the first. */
class ProxyApp implements AutoCloseable {

    final ConfigurableApplicationContext context
    final BankPaymentsGrpc.BankPaymentsBlockingStub calls
    private final ManagedChannel channel

    ProxyApp(String bankUrl, Map<String, Object> settings = [:]) {
        context = new SpringApplicationBuilder(FictionalBankProxyApplication).run(arguments(bankUrl, settings) as String[])
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', grpcPort()).usePlaintext().build()
        calls = TestCaller.of(channel)
    }

    /** The bank answers faster here than a real one, so the tests need not wait as long. All other times are those of production. A setting that is null is left out. */
    static List<String> arguments(String bankUrl, Map<String, Object> settings = [:]) {
        ([
                'spring.datasource.url'     : BankDatabase.url(),
                'spring.grpc.server.port'   : 0,
                'bank-proxy.bank'           : 'PARTNER',
                'bank-proxy.url'            : bankUrl,
                'fictional-bank.key'        : FictionalBank.KEY,
                'fictional-bank.webhook-key': FictionalBank.WEBHOOK_KEY,
                'server.port'               : 0,
                'bank-proxy.connect-timeout': '500ms',
                'bank-proxy.answer-timeout' : '1500ms',
                'bank-proxy.poll-every'     : '50ms',
                // Many of the tests have a bank that does not answer. BreakerSpec has the settings of production.
                'bank-proxy.breaker.calls'  : 1000,
                'management.otlp.metrics.export.enabled': false,
        ] + settings).findAll { it.value != null }.collect { name, value -> "--$name=$value".toString() }
    }

    int grpcPort() {
        context.getBean(GrpcServerLifecycle).port
    }

    /** The port for the messages of the bank. */
    int messagePort() {
        context.environment.getProperty('local.server.port', Integer)
    }

    /** Shows which work is open, which nothing outside the app can tell. */
    Object worker() {
        context.getBean('paymentWorker')
    }

    @Override
    void close() {
        channel.shutdownNow()
        context.close()
    }
}
