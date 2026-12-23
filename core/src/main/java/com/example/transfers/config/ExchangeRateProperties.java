package com.example.transfers.config;

import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("exchange-rates")
public record ExchangeRateProperties(@NotNull Path file) {}
