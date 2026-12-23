package com.example.transfers.models.account;

import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerTransaction;
import java.math.BigDecimal;
import java.util.List;
import lombok.With;

/** The money of one account in one currency. Held money is still posted, but cannot be spent. */
@With
public record Balance(BalanceId id, BigDecimal posted, BigDecimal held) {

    public Balance {
        posted = id.currency().exact(posted);
        held = id.currency().exact(held);
    }

    public Currency currency() {
        return id.currency();
    }

    public BigDecimal available() {
        return posted.subtract(held);
    }

    /** Returns the balance as it is once the ledger transactions are recorded. Those of other balances do not count. */
    public Balance afterAll(List<LedgerTransaction> transactions) {
        Balance balance = this;
        for (LedgerTransaction transaction : transactions) {
            balance = transaction.concerns(id) ? balance.after(transaction) : balance;
        }
        return balance;
    }

    Balance after(LedgerTransaction transaction) {
        BigDecimal amount = transaction.amountFor(id);
        return switch (transaction.kind()) {
            case HOLD -> hold(amount.negate());
            case POST -> withHeld(held.add(amount)).withPosted(posted.add(amount));
            case CANCEL -> withHeld(held.subtract(amount));
            case REVERSE, MOVE -> move(amount);
        };
    }

    Balance hold(BigDecimal amount) {
        requireAvailable(amount);
        return withHeld(held.add(amount));
    }

    void requireAvailable(BigDecimal amount) {
        if (available().compareTo(amount) < 0) {
            throw new InsufficientFundsException(id.accountId(), id.currency().name());
        }
    }

    Balance move(BigDecimal amount) {
        requireAvailable(amount.negate());
        return withPosted(posted.add(amount));
    }
}
