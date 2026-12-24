package com.example.transfers.models.accountbalance;

import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerTransaction;
import java.math.BigDecimal;
import java.util.List;
import lombok.With;

/** The money of one account in one currency. Held money is still posted, but cannot be spent. */
@With
public record AccountBalance(AccountBalanceId id, BigDecimal posted, BigDecimal held) {

    public AccountBalance {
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
    public AccountBalance afterAll(List<LedgerTransaction> transactions) {
        AccountBalance balance = this;
        for (LedgerTransaction transaction : transactions) {
            if (transaction.concerns(id)) {
                BigDecimal amount = transaction.amountFor(id);
                balance = switch (transaction.kind()) {
                    case HOLD -> balance.requireAvailable(amount.negate()).withHeld(balance.held.subtract(amount));
                    case POST -> balance.withHeld(balance.held.add(amount)).withPosted(balance.posted.add(amount));
                    case CANCEL -> balance.withHeld(balance.held.subtract(amount));
                    case REVERSE, MOVE ->
                        balance.requireAvailable(amount.negate()).withPosted(balance.posted.add(amount));
                };
            }
        }
        return balance;
    }

    private AccountBalance requireAvailable(BigDecimal amount) {
        if (available().compareTo(amount) < 0) {
            throw new InsufficientFundsException(id.accountId(), id.currency().name());
        }
        return this;
    }
}
