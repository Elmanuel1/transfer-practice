package com.example.transfers.models.transfer;

/** The money was taken from the sender and waits with us. It goes to the receiver or back to the sender. */
public sealed interface HeldTransfer extends Transfer
        permits ScheduledTransfer, BankTransfer.Pending, BankTransfer.ReturnedEarly {}
