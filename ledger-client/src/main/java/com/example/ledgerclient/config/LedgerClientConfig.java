package com.example.ledgerclient.config;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.LedgerReaderGrpc;
import com.example.ledgerclient.clients.CircuitBreakerLedgerClient;
import com.example.ledgerclient.clients.GrpcLedgerClient;
import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.transfers.clients.BreakerSettings;
import com.example.transfers.clients.ServiceBreaker;
import com.example.transfers.config.Metrics;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ChannelBuilderOptions;
import org.springframework.grpc.client.GrpcChannelFactory;

/** An app that calls the ledger imports this, and ledger-client.properties with its settings. It has to have the metrics module too. */
@Configuration
@EnableConfigurationProperties({BreakerLimits.class, ConfirmLimits.class})
public class LedgerClientConfig {

    @Bean
    LedgerClient ledgerClient(GrpcChannelFactory channels, BreakerLimits limits, ConfirmLimits confirm, Metrics metrics) {
        // The caller decides when to try again, so gRPC does not.
        ChannelBuilderOptions once = ChannelBuilderOptions.defaults().withCustomizer((name, channel) -> channel.disableRetry());
        LedgerClient ledger = new GrpcLedgerClient(
                LedgerGrpc.newBlockingStub(channels.createChannel("ledger-writer", once)),
                LedgerReaderGrpc.newBlockingStub(channels.createChannel("ledger-reader", once)),
                confirm.deadline());
        return new CircuitBreakerLedgerClient(
                ledger,
                breaker("writer", limits.writerWait(), limits, metrics),
                breaker("reader", limits.readerWait(), limits, metrics),
                breaker("posted_balance", limits.readerWait(), limits, metrics),
                metrics);
    }

    private static ServiceBreaker breaker(String target, Duration wait, BreakerLimits limits, Metrics metrics) {
        return new ServiceBreaker(
                "ledger",
                target,
                new BreakerSettings(limits.calls(), limits.failurePercent(), limits.testCalls(), wait),
                failures -> failures
                        // A refusal or an error is an answer, so the ledger is up.
                        .recordResult(LedgerAnswer.NoAnswer.class::isInstance)
                        .recordExceptions(LedgerUnavailableException.class)
                        // Any other failure is one of this app, such as before the call, and says nothing about the ledger.
                        .ignoreException(failed ->
                                !(failed instanceof LedgerUnavailableException || failed instanceof LedgerReadFailedException)),
                metrics);
    }
}
