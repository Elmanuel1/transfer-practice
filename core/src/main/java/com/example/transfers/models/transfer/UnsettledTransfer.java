package com.example.transfers.models.transfer;

/** A bank was asked to pay it, and the ledger does not have yet that the bank did. */
public sealed interface UnsettledTransfer extends Transfer permits BankTransfer.Pending, BankTransfer.ReturnedEarly {}
