package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What the bank said about the status of a payment. {@link StatusCheck} says what that is worth. */
public sealed interface StatusReply {

    /** Null when the bank has not decided. */
    default @Nullable ResultCode result() {
        return switch (this) {
            case Paid _ -> ResultCode.ACSC;
            case Failed _ -> ResultCode.RJCT;
            case InProgress _, NotFound _, UnknownCode _, NoAnswer _ -> null;
        };
    }

    record Paid() implements StatusReply {}

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record Failed(@Nullable String reasonCode) implements StatusReply {}

    record InProgress() implements StatusReply {}

    record NotFound() implements StatusReply {}

    /** A code that the translator does not know. It is never taken as paid or failed. */
    record UnknownCode(String code) implements StatusReply {}

    record NoAnswer() implements StatusReply {}
}
