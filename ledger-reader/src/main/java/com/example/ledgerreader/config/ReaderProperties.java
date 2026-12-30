package com.example.ledgerreader.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Limits how much one instance reads at a time.
 *
 * @param pageSize the most entries in one answer. The contract promises at most 500
 * @param postedReads the most reads of the posted balance at the same time
 */
@Validated
@ConfigurationProperties("ledger.reader")
public record ReaderProperties(@Min(1) @Max(500) int pageSize, @Min(1) int postedReads) {}
