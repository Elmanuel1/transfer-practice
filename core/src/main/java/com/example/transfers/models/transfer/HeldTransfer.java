package com.example.transfers.models.transfer;

/** What a transfer is once its money was taken from the sender and waits with us. */
public sealed interface HeldTransfer extends Transfer permits ScheduledTransfer, BankTransfer.InProgress {}
