package com.example.ledger.repositories.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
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
            SELECT account_id, currency, posted_balance, held_amount
            FROM balances
            WHERE (account_id, currency) IN (:ids)
            """;

    private static final RowMapper<AccountBalance> BALANCE = (row, rowNumber) -> new AccountBalance(
            new AccountBalanceId(row.getString("account_id"), Currency.valueOf(row.getString("currency"))),
            row.getBigDecimal("posted_balance"),
            row.getBigDecimal("held_amount"));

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
                        .thenComparing(change -> change.after().currency().name()))
                .toList();
        return jdbc.sql(
                        """
                        UPDATE balances
                        SET posted_balance = change.posted, held_amount = change.held
                        FROM unnest(:accountIds, :currencies::char(3)[], :posted::numeric[], :held::numeric[],
                                    :postedBefore::numeric[], :heldBefore::numeric[])
                          AS change (account_id, currency, posted, held, posted_before, held_before)
                        WHERE balances.account_id = change.account_id
                          AND balances.currency = change.currency
                          AND balances.posted_balance = change.posted_before
                          AND balances.held_amount = change.held_before
                        """)
                .param("accountIds", inOrder.stream().map(change -> change.after().id().accountId()).toArray(String[]::new))
                .param("currencies", inOrder.stream().map(change -> change.after().currency().name()).toArray(String[]::new))
                .param("posted", inOrder.stream().map(change -> change.after().posted().toPlainString()).toArray(String[]::new))
                .param("held", inOrder.stream().map(change -> change.after().held().toPlainString()).toArray(String[]::new))
                .param("postedBefore", inOrder.stream().map(change -> change.before().posted().toPlainString()).toArray(String[]::new))
                .param("heldBefore", inOrder.stream().map(change -> change.before().held().toPlainString()).toArray(String[]::new))
                .update();
    }

    private static List<Object[]> pairs(Set<AccountBalanceId> ids) {
        return ids.stream()
                .map(id -> new Object[] {id.accountId(), id.currency().name()})
                .toList();
    }
}
