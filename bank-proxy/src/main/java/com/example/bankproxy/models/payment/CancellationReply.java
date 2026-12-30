package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What came back when the bank was asked to cancel a payment. */
public sealed interface CancellationReply extends BankReply
        permits CancellationReply.Received, BankReply.UnknownCode, BankReply.NoAnswer {

    record Received(BankCancellationStatus bankStatus) implements CancellationReply {}

    /** The code, when the message got another answer before. Otherwise null. */
    default @Nullable String contradiction(@Nullable CancellationRequest request, CancellationMessage message) {
        return request != null && this instanceof Received(BankCancellationStatus bankStatus) && request.contradicts(message, bankStatus)
                ? bankStatus.code().name()
                : null;
    }

    static CancellationReply of(BankCancellationStatus.Code code, @Nullable String reasonCode) {
        return new Received(new BankCancellationStatus(code, reasonCode));
    }
}
