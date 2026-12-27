package com.example.transfers.models.transfer;

/** The money can go back to the sender now. After an early return it cannot: the payment has to settle first. */
public sealed interface ReturnableTransfer extends Transfer
        permits ScheduledTransfer, BankTransfer.InProgress, BankTransfer.Settled {}
