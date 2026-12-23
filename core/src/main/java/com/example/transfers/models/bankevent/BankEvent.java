package com.example.transfers.models.bankevent;

import com.example.transfers.models.bank.Bank;
import org.jspecify.annotations.Nullable;

/** What a bank reported, in our own words. The id is unique only within its bank. The reason is an ISO 20022 code. */
public record BankEvent(Bank bank, String eventId, String transferId, BankEventType type, @Nullable String reasonCode) {}
