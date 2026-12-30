package com.example.transfers.models.bankpayment;

import com.example.bankclient.models.payment.Sender;
import com.example.transfers.models.transfer.WaitingForBank;

/** A transfer that waits for its bank, with what the bank wants to know of the sender. */
public record BankPayment(WaitingForBank transfer, Sender sender) {}
