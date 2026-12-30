package com.example.bankclient.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How an app calls the proxies of the banks.
 *
 * @param listDeadline how long a call for a list waits
 */
@Validated
@ConfigurationProperties("bank-client")
record BankProxyClientProperties(
        @NotNull @DurationMin(millis = 100) @DurationMax(seconds = 30) Duration listDeadline, @NotNull @Valid Breaker breaker) {

    /**
     * When an app stops calling the proxy of a bank, and when it tries again.
     *
     * @param calls how many of the last calls count
     * @param failurePercent this share of them without an answer opens the breaker
     * @param testCalls how many calls an open breaker lets through after its wait
     * @param openFor how long it stays open
     */
    record Breaker(
            @Min(1) @Max(1000) int calls,
            @Min(1) @Max(100) int failurePercent,
            @Min(1) @Max(100) int testCalls,
            @NotNull @DurationMin(millis = 100) @DurationMax(minutes = 1) Duration openFor) {}
}
