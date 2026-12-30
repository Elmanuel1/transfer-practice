package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** Says what came back from a request to the bank, with a type for each kind of request. */
public sealed interface BankReply permits SendReply, StatusReply, CancellationReply {

    /** Returns null when the reply gives the payment no result. */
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

    /** Holds a code that the translator does not know, which is never taken as a result. */
    record UnknownCode(String code) implements SendReply, StatusReply, CancellationReply {}

    /** Leaves open whether the bank has the request. */
    record NoAnswer() implements SendReply, StatusReply, CancellationReply {}
}
