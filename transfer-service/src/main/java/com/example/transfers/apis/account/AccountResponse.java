package com.example.transfers.apis.account;

import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.account.Holder;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;

record AccountResponse(String id, Holder holder, List<BalanceResponse> balances) {

    static AccountResponse from(Account account) {
        return new AccountResponse(
                account.id(),
                account.holder(),
                account.balances().stream().map(BalanceResponse::from).toList());
    }

    record BalanceResponse(Currency currency, BigDecimal postedBalance, BigDecimal availableBalance) {

        static BalanceResponse from(Balance balance) {
            return new BalanceResponse(balance.currency(), balance.posted(), balance.available());
        }
    }
}
