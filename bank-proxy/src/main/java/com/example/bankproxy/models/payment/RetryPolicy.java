package com.example.bankproxy.models.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * When a bank is asked again.
 *
 * @param maxSends how often a payment is sent at most, always with the same id
 * @param notFoundTrustedAfter how long after a send the bank can still say that it does not have the payment, although it does
 * @param statusEvery the time between two questions about a payment that has no result
 * @param overdueAfter how long after the first send a person is told that there is no result
 */
public record RetryPolicy(int maxSends, Duration notFoundTrustedAfter, Duration statusEvery, List<Duration> overdueAfter) {

    Instant trustedFrom(SendCount count) {
        return count.lastAt().plus(notFoundTrustedAfter);
    }
}
