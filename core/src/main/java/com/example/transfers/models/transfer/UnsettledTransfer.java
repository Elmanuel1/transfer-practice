package com.example.transfers.models.transfer;

/** Sent to a bank. The ledger has not recorded yet that the bank paid it. */
public sealed interface UnsettledTransfer extends Transfer permits BankTransfer.InProgress, BankTransfer.ReturnedEarly {}
