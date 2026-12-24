package com.example.transfers.models.ledger;

import com.example.transfers.exception.UnbalancedLedgerException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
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
        // In one order, so two with the same entries are equal.
        entries = entries.stream()
                .sorted(Comparator.comparing(LedgerEntry::accountId).thenComparing(LedgerEntry::amount))
                .toList();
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

    /**
     * Whether this one matches its parent. A post takes exactly what was held, and a cancel releases exactly that.
     * A reversal gives back at most what was posted, because a fee can stay with us.
     */
    public boolean matches(LedgerTransaction parent) {
        return Stream.of(this, parent)
                .flatMap(transaction -> transaction.entries().stream())
                .map(entry -> new AccountBalanceId(entry.accountId(), entry.currency()))
                .allMatch(account -> {
                    BigDecimal before = parent.amountFor(account);
                    BigDecimal now = amountFor(account);
                    return switch (kind) {
                        case HOLD, MOVE -> false;
                        case POST -> now.compareTo(before) == 0;
                        case CANCEL -> now.add(before).signum() == 0;
                        case REVERSE -> now.signum() != before.signum() && now.abs().compareTo(before.abs()) <= 0;
                    };
                });
    }

    public BigDecimal amountFor(AccountBalanceId balance) {
        return entries.stream()
                .filter(entry -> entry.accountId().equals(balance.accountId()))
                .map(LedgerEntry::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
