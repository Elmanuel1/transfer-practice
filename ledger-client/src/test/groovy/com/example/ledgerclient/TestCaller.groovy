package com.example.ledgerclient

import com.example.ledgerclient.clients.LedgerClient
import com.example.ledgerclient.config.LedgerClientConfig
import com.example.transfers.config.Metrics
import io.grpc.*
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.grpc.client.autoconfigure.GrpcClientAutoConfiguration
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.grpc.client.GlobalClientInterceptor

/** An app that calls the ledger, with the settings that every app has. */
class TestCaller implements AutoCloseable {

    static {
        NameResolverRegistry.defaultRegistry.register(new Instances())
    }

    private static final List<String> PATIENT = ['--spring.grpc.client.channel.ledger-writer.default.deadline=10s',
                                                '--spring.grpc.client.channel.ledger-reader.default.deadline=10s']

    @Delegate(interfaces = false)
    final LedgerClient ledger
    final MeterRegistry metrics
    private final ConfigurableApplicationContext context

    TestCaller(String... settings) {
        context = new SpringApplicationBuilder(App).web(WebApplicationType.NONE).run('--spring.config.location=classpath:ledger-client.properties', *settings)
        ledger = context.getBean(LedgerClient)
        metrics = context.getBean(MeterRegistry)
    }

    static TestCaller of(List<Integer> writers, List<Integer> readers = [1], String... more) {
        new TestCaller("--ledger.client.writer-target=instances:///${writers.join(',')}".toString(),
                "--ledger.client.reader-target=instances:///${readers.join(',')}".toString(), *more)
    }

    /** Every call from now on ends with an Error of Java, or no longer does. */
    void crashes(boolean crashes) {
        context.getBean(Crash).crashes = crashes
    }

    /** With deadlines that do not fail a slow machine. */
    static TestCaller with(Map<String, String> addresses) {
        new TestCaller(*(addresses.collect { name, address -> "--$name=$address".toString() } + PATIENT))
    }

    /** For a test that is not about time, so a slow machine does not fail it. */
    static TestCaller patient(int port, String... more) {
        of([port], [port], *PATIENT, *more)
    }

    @Override
    void close() {
        context.close()
    }

    // By name, because the class path of the tests also has the ledger itself.
    @ImportAutoConfiguration([GrpcClientAutoConfiguration, SslAutoConfiguration, ConfigurationPropertiesAutoConfiguration, ValidationAutoConfiguration])
    @Import([LedgerClientConfig, Metrics])
    static class App {

        // Fails as an app does that has no memory left.
        @Bean
        @GlobalClientInterceptor
        Crash crash() {
            new Crash()
        }

        @Bean
        MeterRegistry registry() {
            new SimpleMeterRegistry()
        }
    }

    /** Stands in for a DNS name with several addresses: on one machine, the instances differ only in their port. */
    static class Instances extends NameResolverProvider {

        @Override
        NameResolver newNameResolver(URI target, NameResolver.Args args) {
            target.scheme != defaultScheme ? null : new NameResolver() {
                @Override
                String getServiceAuthority() {
                    'ledger'
                }

                @Override
                void start(NameResolver.Listener2 listener) {
                    def addresses = target.path.substring(1).split(',').collect {
                        new EquivalentAddressGroup(new InetSocketAddress('127.0.0.1', it as int))
                    }
                    listener.onResult(NameResolver.ResolutionResult.newBuilder().setAddressesOrError(StatusOr.fromValue(addresses)).build())
                }

                @Override
                void shutdown() {}
            }
        }

        @Override
        String getDefaultScheme() {
            'instances'
        }

        @Override
        protected boolean isAvailable() {
            true
        }

        // Lower than DNS, which stays the default.
        @Override
        protected int priority() {
            1
        }
    }

    static class Crash implements ClientInterceptor {

        volatile boolean crashes

        @Override
        <Q, A> ClientCall<Q, A> interceptCall(MethodDescriptor<Q, A> method, CallOptions options, Channel next) {
            if (crashes) {
                throw new StackOverflowError('made by the test')
            }
            next.newCall(method, options)
        }
    }
}
