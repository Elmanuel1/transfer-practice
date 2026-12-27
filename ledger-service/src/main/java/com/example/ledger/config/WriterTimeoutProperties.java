package com.example.ledger.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How long the writer and PostgreSQL wait for each other. The app does not start with a limit that would lose the connection of a healthy writer,
 * or let a frozen one keep the lock for long.
 *
 * @param connectTimeout for a new connection
 * @param answerTimeout for an answer of PostgreSQL. After it the connection is closed
 * @param lockTimeout for a row that someone else has locked. Shorter than the one for an answer
 * @param statementTimeout for one statement of a save
 * @param transactionTimeout for a whole save. After it the connection ends and the lock is free
 * @param idleTimeout after this long without a word from the app, the connection ends and the lock is free
 */
@Validated
@ConfigurationProperties("ledger.writer")
public record WriterTimeoutProperties(
        @NotNull @DurationMin(seconds = 1) @DurationMax(seconds = 10) Duration connectTimeout,
        @NotNull @DurationMin(seconds = 5) @DurationMax(seconds = 15) Duration answerTimeout,
        @NotNull @DurationMin(millis = 100) @DurationMax(seconds = 4) Duration lockTimeout,
        @NotNull @DurationMin(seconds = 5) @DurationMax(seconds = 10) Duration statementTimeout,
        @NotNull @DurationMin(seconds = 5) @DurationMax(seconds = 15) Duration transactionTimeout,
        @NotNull @DurationMin(seconds = 5) @DurationMax(seconds = 15) Duration idleTimeout) {}
