package com.example.transfers.models.ledger;

import com.example.transfers.exception.UnbalancedLedgerException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One movement of money. Its entries always add up to zero: what leaves one account arrives in another. The parent is
 * the transaction that this one finishes or takes back, such as the HOLD of a POST. A HOLD and a MOVE have none.
 */
public record LedgerTransaction(
        String id,
        String transferId,
        LedgerTransactionKind kind,
        @Nullable String parentLedgerTransactionId,
        Currency currency,
        List<LedgerEntry> entries) {

    public LedgerTransaction {
        entries = List.copyOf(entries);
        BigDecimal total = entries.stream().map(LedgerEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean oneCurrency = entries.stream().map(LedgerEntry::currency).allMatch(currency::equals);
        if (entries.isEmpty() || total.signum() != 0 || !oneCurrency) {
            throw new UnbalancedLedgerException(id, total);
        }
    }

    public boolean concerns(AccountBalanceId balance) {
        return currency == balance.currency()
                && entries.stream().map(LedgerEntry::accountId).anyMatch(balance.accountId()::equals);
    }

    public BigDecimal amountFor(AccountBalanceId balance) {
        return entries.stream()
                .filter(entry -> entry.accountId().equals(balance.accountId()))
                .map(LedgerEntry::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
