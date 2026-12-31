package com.example.transfers.clients;

import com.example.transfers.config.Metrics;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.grpc.ConnectivityState;
import io.grpc.ManagedChannel;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import lombok.extern.slf4j.Slf4j;

/** Does not call a service that is down, so nobody waits for it. Its state is a metric, and its opening and end are in the log. */
@Slf4j
public class ServiceBreaker {

    private final CircuitBreaker breaker;

    /**
     * The service is a word such as ledger, for the metric and the log. The target is a part of it with a breaker of its own.
     * The failures say which results and exceptions mean that the service did not answer.
     */
    public ServiceBreaker(
            String service,
            String target,
            BreakerConfig settings,
            UnaryOperator<CircuitBreakerConfig.Builder> failures,
            Metrics metrics) {
        breaker = CircuitBreaker.of(
                target,
                failures.apply(CircuitBreakerConfig.custom()
                                .slidingWindowSize(settings.calls())
                                .minimumNumberOfCalls(settings.calls())
                                .failureRateThreshold(settings.failurePercent())
                                .permittedNumberOfCallsInHalfOpenState(settings.testCalls())
                                .waitDurationInOpenState(settings.openFor())
                                .writableStackTraceEnabled(false))
                        .build());
        metrics.value(
                service + ".breaker.open",
                "1 when this app does not call the " + service + ", or only tests it, and 0 when it does",
                () -> breaker.getState() == State.CLOSED ? 0 : 1,
                "target",
                target);
        // An open breaker tests the service again and again. Only the first opening and the end are worth a line.
        breaker.getEventPublisher().onStateTransition(change -> {
            switch (change.getStateTransition()) {
                case CLOSED_TO_OPEN ->
                    log.warn(
                            "This app stops calling the {} ({}): at least {}% of the last {} calls got no answer",
                            service, target, settings.failurePercent(), settings.calls());
                case HALF_OPEN_TO_CLOSED -> log.info("This app calls the {} again ({})", service, target);
                default -> log.debug("The breaker of the {} ({}): {}", service, target, change.getStateTransition());
            }
        });
    }

    /** Drops a lost connection when the breaker opens and before it tests, so that the test calls open a new one and wait for it. */
    public void reconnectBeforeTest(ManagedChannel channel) {
        breaker.getEventPublisher().onStateTransition(change -> {
            // By itself, gRPC waits up to 2 minutes between its tries, and calls fail until then. Test calls of other threads can go out
            // before this runs for the test, so the connection is dropped at the opening too.
            if (change.getStateTransition().getToState() != State.CLOSED
                    && channel.getState(false) == ConnectivityState.TRANSIENT_FAILURE) {
                channel.enterIdle();
            }
        });
    }

    /**
     * Throws a CallNotPermittedException, without a call, while the breaker is open. The breaker's own executeSupplier forgets
     * a call that ends with an Error of Java: it would wait forever for the result of such a test call.
     */
    public <T> T call(Supplier<T> call) {
        breaker.acquirePermission();
        return record(call);
    }

    public boolean isOpen() {
        return breaker.getState() == State.OPEN;
    }

    /** Takes work that needs a call for each piece, up to the limit and to the calls that are permitted now, for callPermitted. */
    public <T> List<T> takeWork(int limit, IntFunction<List<T>> take) {
        // A closed breaker counts no permissions. One that is given back later, while the service is tested, would allow another test call.
        if (breaker.getState() == State.CLOSED) {
            return take.apply(limit);
        }
        // One look for work must not hold all test calls: it can find nothing, and others then get none.
        if (!breaker.tryAcquirePermission()) {
            return List.of();
        }
        List<T> work = List.of();
        try {
            work = take.apply(1);
            return work;
        } finally {
            if (work.isEmpty()) {
                breaker.releasePermission();
            }
        }
    }

    /** For work of takeWork whose call is not made after all. It says nothing about the service. */
    public void releasePermission() {
        breaker.releasePermission();
    }

    /** For work of takeWork, and for a call that follows from the answer to it. */
    public <T> T callPermitted(Supplier<T> call) {
        return record(call);
    }

    private <T> T record(Supplier<T> call) {
        long start = breaker.getCurrentTimestamp();
        try {
            T answer = call.get();
            breaker.onResult(breaker.getCurrentTimestamp() - start, breaker.getTimestampUnit(), answer);
            return answer;
        } catch (RuntimeException | Error failed) {
            breaker.onError(breaker.getCurrentTimestamp() - start, breaker.getTimestampUnit(), failed);
            throw failed;
        }
    }
}
