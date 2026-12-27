package com.example.ledgerclient.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * When an app stops calling a ledger that does not answer, and when it tries again. A wait is longer than a call takes, so a call
 * from before it is not taken for a test.
 *
 * @param calls how many of the last calls count
 * @param failurePercent this share of them without an answer opens a breaker
 * @param testCalls how many calls an open breaker lets through after its wait
 * @param writerWait how long the breaker of the writer stays open. Short, because the spare takes over within a second
 * @param readerWait how long those of the reader stay open
 */
@Validated
@ConfigurationProperties("ledger.client.breaker")
public record BreakerProperties(
        @Min(1) @Max(1000) int calls,
        @Min(1) @Max(100) int failurePercent,
        @Min(1) @Max(100) int testCalls,
        @NotNull @DurationMin(millis = 500) @DurationMax(seconds = 10) Duration writerWait,
        @NotNull @DurationMin(seconds = 2) @DurationMax(minutes = 1) Duration readerWait) {}
