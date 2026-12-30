package com.example.transfers.models.transfer;

import org.jspecify.annotations.Nullable;

/** What a transfer is once its money was taken from the sender and waits with us. */
public sealed interface HeldTransfer extends Transfer permits ScheduledTransfer, BankTransfer.InProgress {

    HeldTransfer withCancellation(@Nullable Cancellation cancellation);
}
