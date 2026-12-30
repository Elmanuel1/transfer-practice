package com.example.bankclient.config;

import com.example.bank.generated.BankPaymentsGrpc;
import com.example.bankclient.clients.BankConnection;
import com.example.bankclient.clients.BankProxyClient;
import com.example.bankclient.clients.GrpcBankProxyClient;
import com.example.transfers.clients.BreakerConfig;
import com.example.transfers.clients.ServiceBreaker;
import com.example.transfers.config.Metrics;
import com.example.transfers.models.bank.Bank;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ChannelBuilderOptions;
import org.springframework.grpc.client.GrpcChannelFactory;

/** An app that calls a bank imports this, and bank-client.properties with its settings. It has to have the metrics module too. */
@Configuration
@EnableConfigurationProperties(BankProxyClientProperties.class)
public class BankProxyClientConfig {

    // The same name is in bank.proto.
    private static final Metadata.Key<String> BANK = Metadata.Key.of("bank", Metadata.ASCII_STRING_MARSHALLER);

    @Bean
    BankProxyClient bankProxyClient(GrpcChannelFactory channels, BankProxyClientProperties properties, Metrics metrics) {
        BankProxyClientProperties.Breaker limits = properties.breaker();
        BreakerConfig breaker =
                new BreakerConfig(limits.calls(), limits.failurePercent(), limits.testCalls(), limits.openFor());
        // The caller decides when to try again, so gRPC does not.
        ChannelBuilderOptions once = ChannelBuilderOptions.defaults().withCustomizer((name, channel) -> channel.disableRetry());
        Map<Bank, BankConnection> connections = new EnumMap<>(Bank.class);
        for (Bank bank : Bank.values()) {
            String channel = "bank-proxy-" + bank.name().toLowerCase(Locale.ROOT);
            // With it, a proxy refuses the calls for another bank.
            Metadata headers = new Metadata();
            headers.put(BANK, bank.name());
            connections.put(
                    bank,
                    new BankConnection(
                            BankPaymentsGrpc.newBlockingStub(channels.createChannel(channel, once))
                                    .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers)),
                            new ServiceBreaker(
                                    "proxy",
                                    bank.name(),
                                    breaker,
                                    // A failure of this app itself, such as before the call, says nothing about the proxy.
                                    failures -> failures.recordException(BankConnection::gotNoAnswer)
                                            .ignoreException(failed -> !(failed instanceof StatusRuntimeException)),
                                    metrics)));
        }
        return new GrpcBankProxyClient(connections, properties.listDeadline());
    }
}
