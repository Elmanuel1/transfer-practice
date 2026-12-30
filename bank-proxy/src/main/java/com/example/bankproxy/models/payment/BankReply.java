package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What the bank replied to a request. Each kind of request has its own replies, and these two are possible for all of them. */
public sealed interface BankReply permits SendReply, StatusReply, CancellationReply {

    /** Null when the reply gives the payment no result. */
    default @Nullable ResultCode result() {
        return switch (this) {
            case SendReply.Paid _, StatusReply.Paid _ -> ResultCode.ACSC;
            case SendReply.Failed _, StatusReply.Failed _ -> ResultCode.RJCT;
            case SendReply.InProgress _,
                    StatusReply.InProgress _,
                    StatusReply.NotFound _,
                    CancellationReply.Received _,
                    UnknownCode _,
                    NoAnswer _ -> null;
        };
    }

    /** A code that the translator does not know. It is never taken as a result. */
    record UnknownCode(String code) implements SendReply, StatusReply, CancellationReply {}

    /** The bank may have the request or not. */
    record NoAnswer() implements SendReply, StatusReply, CancellationReply {}
}
