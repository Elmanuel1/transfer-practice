package com.example.transfers.models.transfer;

import org.jspecify.annotations.Nullable;

/** Sent to a bank. The ledger has not recorded yet that the bank paid it. */
public sealed interface UnsettledTransfer extends Transfer permits BankTransfer.InProgress, BankTransfer.ReturnedEarly {

    UnsettledTransfer withCancellation(@Nullable Cancellation cancellation);
}
