package com.example.transfers.apis.account;

import com.example.transfers.models.account.Account;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.user.User;
import java.math.BigDecimal;
import java.util.List;

record AccountResponse(String id, HolderResponse holder, List<BalanceResponse> balances) {

    static AccountResponse from(Account account, List<AccountBalance> balances) {
        return new AccountResponse(
                account.id(),
                HolderResponse.from(account.user()),
                balances.stream().map(BalanceResponse::from).toList());
    }

    record HolderResponse(String name, String street, String postcode, String town, String country) {

        static HolderResponse from(User user) {
            return new HolderResponse(user.name(), user.street(), user.postcode(), user.town(), user.country());
        }
    }

    record BalanceResponse(Currency currency, BigDecimal postedBalance, BigDecimal availableBalance) {

        static BalanceResponse from(AccountBalance balance) {
            return new BalanceResponse(balance.currency(), balance.posted(), balance.available());
        }
    }
}
