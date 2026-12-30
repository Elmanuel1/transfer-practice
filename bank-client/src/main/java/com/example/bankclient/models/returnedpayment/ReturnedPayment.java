package com.example.bankclient.models.returnedpayment;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Money that a bank sent back after it had paid. The reason is an ISO 20022 code, when the bank gave one. */
public record ReturnedPayment(
        String paymentId, BigDecimal amount, Currency currency, @Nullable String reasonCode, Instant receivedAt) {}
