package com.example.bankproxy.models.returnedpayment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Money that the bank sent back after it paid. The reason is an ISO 20022 code, when the bank gave one. */
public record ReturnedPayment(
        PaymentId paymentId, BigDecimal amount, Currency currency, @Nullable String reasonCode, Instant receivedAt) {}
