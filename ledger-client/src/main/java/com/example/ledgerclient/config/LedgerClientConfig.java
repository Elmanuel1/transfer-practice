package com.example.ledgerclient.config;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.LedgerReaderGrpc;
import com.example.ledgerclient.clients.CircuitBreakerLedgerClient;
import com.example.ledgerclient.clients.GrpcLedgerClient;
import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.transfers.clients.BreakerConfig;
import com.example.transfers.clients.ServiceBreaker;
import com.example.transfers.config.Metrics;
import io.grpc.ManagedChannel;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ChannelBuilderOptions;
import org.springframework.grpc.client.GrpcChannelFactory;

/** An app that calls the ledger imports this, and ledger-client.properties with its settings. It has to have the metrics module too. */
@Configuration
@EnableConfigurationProperties({BreakerProperties.class, LedgerConfirmProperties.class})
public class LedgerClientConfig {

    @Bean
    LedgerClient ledgerClient(GrpcChannelFactory channels, BreakerProperties properties, LedgerConfirmProperties confirm, Metrics metrics) {
        // The caller decides when to try again, so gRPC does not.
        ChannelBuilderOptions once = ChannelBuilderOptions.defaults().withCustomizer((name, channel) -> channel.disableRetry());
        ManagedChannel writer = channels.createChannel("ledger-writer", once);
        ManagedChannel reader = channels.createChannel("ledger-reader", once);
        LedgerClient ledgerClient = new GrpcLedgerClient(
                LedgerGrpc.newBlockingStub(writer),
                LedgerReaderGrpc.newBlockingStub(reader),
                confirm.deadline());
        return new CircuitBreakerLedgerClient(
                ledgerClient,
                breaker("writer", writer, properties.writerWait(), properties, metrics),
                breaker("reader", reader, properties.readerWait(), properties, metrics),
                breaker("posted_balance", reader, properties.readerWait(), properties, metrics),
                metrics);
    }

    private static ServiceBreaker breaker(
            String target, ManagedChannel channel, Duration wait, BreakerProperties properties, Metrics metrics) {
        ServiceBreaker breaker = new ServiceBreaker(
                "ledger",
                target,
                new BreakerConfig(properties.calls(), properties.failurePercent(), properties.testCalls(), wait),
                failures -> failures
                        // A refusal or an error is an answer, so the ledger is up.
                        .recordResult(LedgerResult.NoAnswer.class::isInstance)
                        .recordExceptions(LedgerUnavailableException.class)
                        // Any other failure is one of this app, such as before the call, and says nothing about the ledger.
                        .ignoreException(failed ->
                                !(failed instanceof LedgerUnavailableException || failed instanceof LedgerReadFailedException)),
                metrics);
        breaker.reconnectBeforeTest(channel);
        return breaker;
    }
}
