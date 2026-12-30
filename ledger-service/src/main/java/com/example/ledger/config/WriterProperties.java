package com.example.ledger.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How much the writer takes on.
 *
 * @param batchSize the most requests that are saved together
 * @param queueSize the most requests that wait. The next one fails at once
 * @param cachedBalances the most balances that are kept in memory. The smallest number is far more than one batch needs
 */
@Validated
@ConfigurationProperties("ledger.writer")
public record WriterProperties(
        @Min(1) @Max(1_000) int batchSize,
        @Min(1) @Max(1_000_000) int queueSize,
        @Min(10_000) @Max(10_000_000) int cachedBalances) {}
