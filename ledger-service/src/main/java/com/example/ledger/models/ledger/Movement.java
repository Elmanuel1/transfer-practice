package com.example.ledger.models.ledger;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerEntry;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

/** Money from one account to another, in one currency. The sender pays the fee on top, and it goes to our fee account. */
public record Movement(LedgerAccount from, LedgerAccount to, BigDecimal amount, BigDecimal fee, Currency currency) {

    public Movement {
        amount = currency.exact(amount);
        fee = currency.exact(fee);
    }

    public BigDecimal total() {
        return amount.add(fee);
    }

    Movement withoutFee() {
        return new Movement(from, to, amount, BigDecimal.ZERO, currency);
    }

    /** As the tables store it: money out is negative, and all of them add up to zero. */
    List<LedgerEntry> entries() {
        return Stream.of(
                        new LedgerEntry(from.id(), total().negate(), currency),
                        new LedgerEntry(to.id(), amount, currency),
                        new LedgerEntry(new LedgerAccount.FeeIncome(currency).id(), fee, currency))
                .filter(entry -> entry.amount().signum() != 0)
                .toList();
    }
}
