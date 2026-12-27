package com.example.fictionalbankproxy.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * What only this bank needs.
 *
 * @param key signs each request, so the bank knows that it is from us
 * @param webhookKey signs each message of the bank, so we know that it is from the bank
 */
@Validated
@ConfigurationProperties("fictional-bank")
public record FictionalBankProperties(@NotBlank String key, @NotBlank String webhookKey) {

    /** The keys must not reach a log. */
    @Override
    public String toString() {
        return "FictionalBankProperties[***]";
    }
}
