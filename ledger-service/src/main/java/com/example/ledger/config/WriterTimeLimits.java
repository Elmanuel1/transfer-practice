package com.example.ledger.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * What PostgreSQL allows the writer. The app does not start with a limit that would lose the connection of a healthy writer,
 * or let a frozen one keep the lock for long.
 *
 * @param lockTimeout for a row that someone else has locked. It ends before the driver gives up after 5 seconds
 * @param statementTimeout for one statement of a save
 * @param idleTimeout after this long without a word from the app, the connection ends and the lock is free
 */
@Validated
@ConfigurationProperties("ledger.writer")
public record WriterTimeLimits(
        @NotNull @DurationMin(millis = 100) @DurationMax(seconds = 4) Duration lockTimeout,
        @NotNull @DurationMin(seconds = 5) @DurationMax(seconds = 10) Duration statementTimeout,
        @NotNull @DurationMin(seconds = 5) @DurationMax(seconds = 15) Duration idleTimeout) {}
