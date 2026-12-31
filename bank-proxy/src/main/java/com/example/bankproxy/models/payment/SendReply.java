package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What the bank said when it got a payment. It is not a status check, so it can never lead to a second send or a refund. */
public sealed interface SendReply extends BankReply
        permits SendReply.Paid, SendReply.Failed, SendReply.InProgress, BankReply.UnknownCode, BankReply.NoAnswer {

    record Paid() implements SendReply {}

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record Failed(@Nullable String reasonCode) implements SendReply {}

    record InProgress() implements SendReply {}
}
