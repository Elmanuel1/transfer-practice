package com.example.ledger.repositories.account;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountRepositoryImpl implements AccountRepository {

    private final JdbcClient jdbc;

    // Only an account of our own has a currency, so a customer is never found.
    @Override
    public Set<AccountBalanceId> findOurOwn(Set<AccountBalanceId> ids) {
        return jdbc.sql("SELECT id, currency FROM accounts WHERE (id, currency) IN (:ids)")
                .param(
                        "ids",
                        ids.stream()
                                .map(id -> new Object[] {id.accountId(), id.currency().name()})
                                .toList())
                .query((row, rowNumber) ->
                        new AccountBalanceId(row.getString("id"), Currency.valueOf(row.getString("currency"))))
                .set();
    }
}
