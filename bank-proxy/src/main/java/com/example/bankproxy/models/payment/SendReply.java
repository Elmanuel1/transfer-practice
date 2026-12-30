package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What the bank said when it got a payment. It is not a status check, so it can never lead to a second send or a refund. */
public sealed interface SendReply {

    /** Null when the bank has not decided. */
    default @Nullable ResultCode result() {
        return switch (this) {
            case Paid _ -> ResultCode.ACSC;
            case Failed _ -> ResultCode.RJCT;
            case InProgress _, UnknownCode _, NoAnswer _ -> null;
        };
    }

    record Paid() implements SendReply {}

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record Failed(@Nullable String reasonCode) implements SendReply {}

    record InProgress() implements SendReply {}

    /** A code that the translator does not know. It is never taken as paid or failed. */
    record UnknownCode(String code) implements SendReply {}

    /** The bank may have the payment or not. */
    record NoAnswer() implements SendReply {}
}
