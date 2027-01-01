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
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import spock.util.concurrent.PollingConditions

import java.util.concurrent.ConcurrentHashMap

/** One instance of the app. The tests start and stop it themselves, because a second one would take payments from the first. */
class ProxyApp implements AutoCloseable {

    static final List<String> JOBS = ['sendJob', 'checkJob', 'cancelJob']

    final ConfigurableApplicationContext context
    final BankPaymentsGrpc.BankPaymentsBlockingStub calls
    private static final Set<ProxyApp> RUNNING = ConcurrentHashMap.newKeySet()
    private final ManagedChannel channel

    ProxyApp(String bankUrl, Map<String, Object> settings = [:]) {
        context = new SpringApplicationBuilder(FictionalBankProxyApplication).run(arguments(bankUrl, settings) as String[])
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', grpcPort()).usePlaintext().build()
        calls = TestCaller.of(channel)
        RUNNING << this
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
                'bank-proxy.message-retry-after': '100ms',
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

    /** The log lines and counters of a change come after it is saved. Once no work is open, they are all there. */
    static void awaitIdle() {
        new PollingConditions(timeout: 5, delay: 0.01).eventually {
            assert RUNNING.every { app ->
                def calls = app.context.environment.getRequiredProperty('bank-proxy.open-calls', Integer)
                JOBS.every { app.work(it).freeCalls.availablePermits() == calls }
                        && app.context.getBean(ThreadPoolTaskScheduler).activeCount == 0
            }
        }
    }

    /** Shows which work of a job is open, which nothing outside the app can tell. */
    Object work(String job) {
        def bean = context.getBean(job)
        bean.class.superclass.getDeclaredField('dueWork').tap { accessible = true }.get(bean)
    }

    @Override
    void close() {
        RUNNING.remove(this)
        channel.shutdownNow()
        context.close()
    }
}
