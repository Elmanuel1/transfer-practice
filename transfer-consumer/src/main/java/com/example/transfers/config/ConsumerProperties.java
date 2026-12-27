package com.example.transfers.config;

import com.example.transfers.models.bank.Bank;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** The app does not start when a value is missing or makes no sense. */
@Validated
@ConfigurationProperties("transfer-consumer")
public record ConsumerProperties(
        @NotBlank String topic,
        @NotNull Map<Bank, @NotBlank String> paymentTopics,
        @NotEmpty List<@DurationMin(seconds = 1) Duration> retryDelays,
        @NotNull @DurationMin Duration firstRequestMinAge,
        @NotNull @DurationMin(minutes = 1) Duration firstRequestMaxAge) {}
