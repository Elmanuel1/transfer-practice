package com.example.bankclient

import com.example.bankclient.clients.BankProxyClient
import com.example.bankclient.config.BankProxyClientConfig
import com.example.transfers.config.Metrics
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

/** An app that calls the proxies, with the settings that every app has. */
class TestCaller implements AutoCloseable {

    @Delegate(interfaces = false)
    final BankProxyClient bankProxyClient
    private final ConfigurableApplicationContext context

    TestCaller(String... settings) {
        context = new SpringApplicationBuilder(App).web(WebApplicationType.NONE).run('--spring.config.location=classpath:bank-client.properties', *settings)
        bankProxyClient = context.getBean(BankProxyClient)
    }

    static TestCaller of(FakeProxy partner, FakeProxy north, String... more) {
        new TestCaller("--bank-client.partner-target=$partner.target".toString(), "--bank-client.north-target=$north.target".toString(), *more)
    }

    double breakerOpen(String bank) {
        context.getBean(MeterRegistry).get('proxy.breaker.open').tag('target', bank).gauge().value()
    }

    @Override
    void close() {
        context.close()
    }

    // By name, so nothing else starts.
    @ImportAutoConfiguration([GrpcClientAutoConfiguration, SslAutoConfiguration, ConfigurationPropertiesAutoConfiguration, ValidationAutoConfiguration])
    @Import([BankProxyClientConfig, Metrics])
    static class App {

        @Bean
        MeterRegistry registry() {
            new SimpleMeterRegistry()
        }
    }
}
