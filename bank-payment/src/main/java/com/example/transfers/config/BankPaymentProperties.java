package com.example.transfers.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How the transfers that wait for a bank are followed.
 *
 * @param every the time between two runs of the job
 * @param after how long a transfer waits before the job asks for it
 * @param size how many payments one call asks for
 * @param sendLimit a payment that was not sent by then is cancelled, and a person is told
 * @param resultLimit how long the result may take before a person is told
 */
@Validated
@ConfigurationProperties("bank-payment")
public record BankPaymentProperties(
        @NotNull @DurationMin(seconds = 1) Duration every,
        @NotNull @DurationMin Duration after,
        @Min(1) @Max(100) int size,
        @NotNull @DurationMin(minutes = 1) Duration sendLimit,
        @NotNull @DurationMin(minutes = 1) Duration resultLimit) {}
