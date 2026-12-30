package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What the bank said about the status of a payment. {@link StatusCheck} says what that is worth. */
public sealed interface StatusReply extends BankReply
        permits StatusReply.Paid, StatusReply.Failed, StatusReply.InProgress, StatusReply.NotFound, BankReply.UnknownCode, BankReply.NoAnswer {

    record Paid() implements StatusReply {}

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record Failed(@Nullable String reasonCode) implements StatusReply {}

    record InProgress() implements StatusReply {}

    record NotFound() implements StatusReply {}
}
