package com.example.bankproxy.config;

import com.example.bankproxy.exception.TimeLimitException;
import com.example.bankproxy.models.payment.RetryPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How the proxy talks to its bank. The app does not start when a call could still run after another instance took its payment.
 *
 * @param bank the name that the apps call this bank by. A call for another bank is refused
 * @param url the address of the bank
 * @param connectTimeout for a new connection
 * @param answerTimeout for the whole answer, with its body
 * @param sendValidFor a send that was saved longer ago than this is not made any more
 * @param claimFor how long one instance has a payment for itself
 * @param pollEvery how often each instance looks for payments that are due, and for messages of the bank that are not processed
 * @param openCalls the most first sends, and the most follow-up requests, that one instance makes at a time. A later send counts as a follow-up request. With 0 it only saves payments
 * @param batchSize the most payments that one statement picks, the most replies of the bank that are saved together, and the most messages of the bank that are processed together
 * @param maxSends how often a payment is sent at most. The table allows 3
 * @param notFoundCountsAfter how long after the end of a send the bank can still say that it does not have the payment, although it does
 * @param statusEvery the time between two status requests for a payment that has no result
 * @param overdueAfter how long after the first send a person is told that there is no result
 * @param takesCancellationRequests whether this bank can be asked to cancel a payment
 * @param cancellationStatusEvery the time between two status requests right after a cancellation request
 * @param cancellationStatusFor how long after a cancellation request the status requests go out that often
 * @param messageValidFor how far the time of a signed message can be from now, so nobody can use an old one again
 * @param messageRetryAfter how long a message of the bank that could not be processed is set aside
 * @param stopUnsentAfter a payment that waited this long, and whose bank is not called now, is not sent any more
 */
@Validated
@ConfigurationProperties("bank-proxy")
public record BankProxyProperties(
        @NotBlank String bank,
        @NotNull URI url,
        @NotNull @DurationMin(millis = 1) Duration connectTimeout,
        @NotNull @DurationMin(millis = 1) Duration answerTimeout,
        @NotNull @DurationMin(millis = 1) Duration sendValidFor,
        @NotNull Duration claimFor,
        @NotNull @DurationMin(millis = 1) Duration pollEvery,
        @Min(0) int openCalls,
        @Min(1) int batchSize,
        @Min(1) @Max(3) int maxSends,
        @NotNull Duration notFoundCountsAfter,
        @NotNull @DurationMin(millis = 1) Duration statusEvery,
        @NotEmpty List<@NotNull Duration> overdueAfter,
        @NotNull Boolean takesCancellationRequests,
        @NotNull @DurationMin(millis = 1) Duration cancellationStatusEvery,
        @NotNull Duration cancellationStatusFor,
        @NotNull @DurationMin(millis = 1) Duration messageValidFor,
        @NotNull @DurationMin(millis = 1) Duration messageRetryAfter,
        @NotNull @DurationMin(millis = 1) Duration stopUnsentAfter,
        @NotNull @Valid Breaker breaker) {

    /** When the proxy stops calling a bank that does not answer. See BreakerConfig. */
    public record Breaker(
            @Min(1) int calls,
            @Min(1) @Max(100) int failurePercent,
            @Min(1) int testCalls,
            @NotNull @DurationMin(millis = 1) Duration openFor) {}

    @AssertTrue(message = "bank-proxy.url must begin with https, unless the bank is on this machine")
    boolean isEncryptedOrLocal() {
        return url == null || "https".equals(url.getScheme()) || Set.of("127.0.0.1", "localhost", "[::1]").contains(String.valueOf(url.getHost()));
    }

    /** Checks the times that depend on each other. */
    public RetryPolicy retryPolicy() {
        Duration longestCall = sendValidFor.plus(connectTimeout).plus(answerTimeout);
        if (longestCall.compareTo(claimFor) >= 0 || claimFor.compareTo(notFoundCountsAfter) >= 0) {
            throw new TimeLimitException(longestCall, claimFor, notFoundCountsAfter);
        }
        // A send is saved first, and can reach the bank until its call ends.
        return new RetryPolicy(maxSends, longestCall.plus(notFoundCountsAfter), statusEvery, overdueAfter, takesCancellationRequests, cancellationStatusEvery, cancellationStatusFor);
    }
}
