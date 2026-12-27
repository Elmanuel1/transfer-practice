package com.example.ledgerclient.config;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.LedgerReaderGrpc;
import com.example.ledgerclient.clients.CircuitBreakerLedgerClient;
import com.example.ledgerclient.clients.GrpcLedgerClient;
import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.transfers.config.Metrics;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ChannelBuilderOptions;
import org.springframework.grpc.client.GrpcChannelFactory;

/** An app that calls the ledger imports this, and ledger-client.properties with its settings. It has to have the metrics module too. */
@Slf4j
@Configuration
@EnableConfigurationProperties({BreakerProperties.class, LedgerConfirmProperties.class})
public class LedgerClientConfig {

    @Bean
    LedgerClient ledgerClient(GrpcChannelFactory channels, BreakerProperties properties, LedgerConfirmProperties confirm, Metrics metrics) {
        // The caller decides when to try again, so gRPC does not.
        ChannelBuilderOptions once = ChannelBuilderOptions.defaults().withCustomizer((name, channel) -> channel.disableRetry());
        LedgerClient ledger = new GrpcLedgerClient(
                LedgerGrpc.newBlockingStub(channels.createChannel("ledger-writer", once)),
                LedgerReaderGrpc.newBlockingStub(channels.createChannel("ledger-reader", once)),
                confirm.deadline());
        return new CircuitBreakerLedgerClient(
                ledger,
                breaker("writer", properties.writerWait(), properties, metrics),
                breaker("reader", properties.readerWait(), properties, metrics),
                breaker("posted_balance", properties.readerWait(), properties, metrics),
                metrics);
    }

    private static CircuitBreaker breaker(String target, Duration wait, BreakerProperties properties, Metrics metrics) {
        CircuitBreaker breaker = CircuitBreaker.of(
                target,
                CircuitBreakerConfig.custom()
                        .slidingWindowSize(properties.calls())
                        .minimumNumberOfCalls(properties.calls())
                        .failureRateThreshold(properties.failurePercent())
                        .permittedNumberOfCallsInHalfOpenState(properties.testCalls())
                        .waitDurationInOpenState(wait)
                        // A refusal or an error is an answer, so the ledger is up.
                        .recordResult(LedgerAnswer.NoAnswer.class::isInstance)
                        .recordExceptions(LedgerUnavailableException.class)
                        // Any other failure is one of this app, such as before the call, and says nothing about the ledger.
                        .ignoreException(failed ->
                                !(failed instanceof LedgerUnavailableException || failed instanceof LedgerReadFailedException))
                        .writableStackTraceEnabled(false)
                        .build());
        metrics.value(
                "ledger.breaker.open",
                "1 when this app does not call the ledger, or only tests it, and 0 when it does",
                () -> breaker.getState() == State.CLOSED ? 0 : 1,
                "target",
                target);
        // An open breaker tests the ledger again and again. Only the first opening and the end are worth a line.
        breaker.getEventPublisher().onStateTransition(change -> {
            switch (change.getStateTransition()) {
                case CLOSED_TO_OPEN ->
                    log.warn(
                            "This app stops calling the ledger ({}): at least {}% of the last {} calls got no answer",
                            target, properties.failurePercent(), properties.calls());
                case HALF_OPEN_TO_CLOSED -> log.info("This app calls the ledger again ({})", target);
                default -> log.debug("The breaker of the ledger ({}): {}", target, change.getStateTransition());
            }
        });
        return breaker;
    }
}
