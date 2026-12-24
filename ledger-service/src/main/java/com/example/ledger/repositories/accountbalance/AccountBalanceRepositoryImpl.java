package com.example.ledger.repositories.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountBalanceRepositoryImpl implements AccountBalanceRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    @Override
    public List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids) {
        return jdbc.sql(
                        """
                        SELECT account_id, currency, posted_balance, held_amount
                        FROM balances
                        WHERE (account_id, currency) IN (:ids)
                        ORDER BY account_id, currency
                        FOR UPDATE
                        """)
                .param("ids", rows(ids))
                .query((row, rowNumber) -> new AccountBalance(
                        new AccountBalanceId(row.getString("account_id"), Currency.valueOf(row.getString("currency"))),
                        row.getBigDecimal("posted_balance"),
                        row.getBigDecimal("held_amount")))
                .list();
    }

    @Override
    public Set<AccountBalanceId> findOurOwnAccounts(Set<AccountBalanceId> ids) {
        return jdbc.sql("SELECT id, currency FROM accounts WHERE (id, currency) IN (:ids)")
                .param("ids", rows(ids))
                .query((row, rowNumber) ->
                        new AccountBalanceId(row.getString("id"), Currency.valueOf(row.getString("currency"))))
                .set();
    }

    @Override
    public void updateAll(DbTransaction tx, List<AccountBalance> balances) {
        batch.batchUpdate(
                "UPDATE balances SET posted_balance = ?, held_amount = ? WHERE account_id = ? AND currency = ?",
                balances.stream()
                        .map(balance -> new Object[] {
                            balance.posted(), balance.held(), balance.id().accountId(), balance.currency().name()
                        })
                        .toList());
    }

    private static List<Object[]> rows(Set<AccountBalanceId> ids) {
        return ids.stream()
                .map(id -> new Object[] {id.accountId(), id.currency().name()})
                .toList();
    }
}
