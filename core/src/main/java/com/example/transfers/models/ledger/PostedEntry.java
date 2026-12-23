package com.example.transfers.models.ledger;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

/** One change to a posted balance. */
public record PostedEntry(String transferId, BigDecimal amount, Currency currency) {}
