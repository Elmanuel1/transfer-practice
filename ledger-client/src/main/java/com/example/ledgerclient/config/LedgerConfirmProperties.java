package com.example.ledgerclient.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** How long a call that confirms many requests waits for its answer. */
@Validated
@ConfigurationProperties("ledger.client.confirm")
public record LedgerConfirmProperties(@NotNull @DurationMin(seconds = 1) @DurationMax(minutes = 1) Duration deadline) {}
