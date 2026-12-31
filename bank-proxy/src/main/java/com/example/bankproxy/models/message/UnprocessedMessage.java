package com.example.bankproxy.models.message;

import com.example.bankproxy.models.payment.PaymentId;

/** Names a saved message that has not changed its payment yet. */
public record UnprocessedMessage(long id, PaymentId paymentId) {}
