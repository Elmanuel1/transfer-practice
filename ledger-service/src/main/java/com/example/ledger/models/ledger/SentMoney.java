package com.example.ledger.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.math.BigDecimal;

/** What the sender pays. The fee is in the same currency, on top of the amount. */
public record SentMoney(String accountId, Amount amount, BigDecimal fee) {

    AccountBalanceId sender() {
        return new AccountBalanceId(accountId, amount.currency());
    }
}
