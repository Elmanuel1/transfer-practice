package com.example.transfers.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * When the job asks what became of a request, and when a person has to look.
 *
 * @param every the time between two runs
 * @param after how long a request waits before the job asks for it
 * @param size how many requests one call asks for
 * @param takeMoneyLimit how long a request that takes money may wait. After that, a first one is closed, or a bank payment is given back
 * @param recordResultLimit how long a request that records a result may wait
 * @param timeForJob how much longer than its limit a request waits before a person is told. Longer than the time between two runs
 */
@Validated
@ConfigurationProperties("manual-confirm")
record ConfirmProperties(
        @NotNull @DurationMin(seconds = 1) Duration every,
        @NotNull @DurationMin Duration after,
        @Min(1) @Max(100) int size,
        @NotNull @DurationMin(minutes = 5) Duration takeMoneyLimit,
        @NotNull @DurationMin(minutes = 1) Duration recordResultLimit,
        @NotNull @DurationMin Duration timeForJob) {}
