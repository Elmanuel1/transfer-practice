package com.example.transfers.models.accountbalance;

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

    /** The balance once these are recorded, overdrawn when there is too little money. Those of other balances do not count. */
    public AccountBalance afterAll(List<LedgerTransaction> transactions) {
        AccountBalance balance = this;
        for (LedgerTransaction transaction : transactions) {
            if (transaction.concerns(id)) {
                BigDecimal amount = transaction.amountFor(id);
                balance = switch (transaction.kind()) {
                    case HOLD, CANCEL -> balance.withHeld(balance.held.subtract(amount));
                    case POST -> balance.withHeld(balance.held.add(amount)).withPosted(balance.posted.add(amount));
                    case REVERSE, MOVE -> balance.withPosted(balance.posted.add(amount));
                };
            }
        }
        return balance;
    }

    public boolean isOverdrawn() {
        return available().signum() < 0;
    }
}
