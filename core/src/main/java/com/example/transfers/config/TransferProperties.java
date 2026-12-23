package com.example.transfers.config;

import org.jspecify.annotations.Nullable;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** An app does not start when a value is missing or makes no sense. */
@Validated
@ConfigurationProperties("transfers")
record TransferProperties(
        @NotNull @DecimalMin("0") @DecimalMax(value = "1", inclusive = false) BigDecimal feeRate,
        @NotNull @DurationMin(seconds = 1) Duration quoteValidFor,
        @NotNull @PositiveOrZero @Max(365) Integer maxDaysAhead,
        @Nullable @PositiveOrZero @Digits(integer = 2, fraction = 2) BigDecimal defaultMaxRateChangePercent) {}
