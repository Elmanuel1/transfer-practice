package com.example.transfers.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("exchange-rates")
public record ExchangeRateProperties(
        @NotNull @DurationMin(seconds = 1) Duration cacheFor, @NotNull @DurationMin(seconds = 1) Duration maxAge) {}
