package com.example.transfers.config;

import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("exchange-rates")
public record RateSourceProperties(@NotNull Path file, @NotNull Duration fetchEvery) {}
