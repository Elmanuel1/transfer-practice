package com.example.ledger.repositories.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.DbTransaction;
import com.example.ledger.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountBalanceRepositoryImpl implements AccountBalanceRepository {

    private static final String FIND =
            """
            SELECT account_id, currency, balance
            FROM balances
            WHERE (account_id, currency) IN (:ids)
            """;

    private static final RowMapper<AccountBalance> BALANCE = (row, rowNumber) -> new AccountBalance(
            new AccountBalanceId(row.getString("account_id"), Currency.valueOf(row.getString("currency"))),
            row.getBigDecimal("balance"));

    private final JdbcClient jdbc;

    @Override
    public List<AccountBalance> findAllByIds(Set<AccountBalanceId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(FIND)
                .param("ids", pairs(ids))
                .query(BALANCE)
                .list();
    }

    @Override
    public List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(FIND + "ORDER BY account_id, currency FOR UPDATE")
                .param("ids", pairs(ids))
                .query(BALANCE)
                .list();
    }

    @Override
    public int updateAll(DbTransaction tx, List<BalanceChange> changes) {
        // In one order, so that two batches take turns on the balances they share.
        List<BalanceChange> inOrder = changes.stream()
                .sorted(Comparator.comparing((BalanceChange change) -> change.after().id().accountId())
                        .thenComparing(change -> change.after().id().currency().name()))
                .toList();
        return jdbc.sql(
                        """
                        UPDATE balances
                        SET balance = change.balance
                        FROM unnest(:accountIds, :currencies::char(3)[], :balances::numeric[], :balancesBefore::numeric[])
                          AS change (account_id, currency, balance, balance_before)
                        WHERE balances.account_id = change.account_id
                          AND balances.currency = change.currency
                          AND balances.balance = change.balance_before
                        """)
                .param("accountIds", inOrder.stream().map(change -> change.after().id().accountId()).toArray(String[]::new))
                .param("currencies", inOrder.stream().map(change -> change.after().id().currency().name()).toArray(String[]::new))
                .param("balances", inOrder.stream().map(change -> change.after().balance().toPlainString()).toArray(String[]::new))
                .param("balancesBefore", inOrder.stream().map(change -> change.before().balance().toPlainString()).toArray(String[]::new))
                .update();
    }

    private static List<Object[]> pairs(Set<AccountBalanceId> ids) {
        return ids.stream()
                .map(id -> new Object[] {id.accountId(), id.currency().name()})
                .toList();
    }
}
