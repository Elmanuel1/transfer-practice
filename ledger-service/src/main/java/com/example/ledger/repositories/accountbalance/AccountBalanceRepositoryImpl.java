package com.example.ledger.repositories.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final JdbcTemplate batches;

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
        // In one order, so two batches that change the same balances take turns, and do not block each other.
        List<BalanceChange> inOrder = changes.stream()
                .sorted(Comparator.comparing((BalanceChange change) -> change.after().id().accountId())
                        .thenComparing(change -> change.after().currency().name()))
                .toList();
        int[][] updated = batches.batchUpdate(
                """
                UPDATE balances
                SET posted_balance = ?, held_amount = ?
                WHERE account_id = ? AND currency = ? AND posted_balance = ? AND held_amount = ?
                """,
                inOrder,
                inOrder.size(),
                (row, change) -> {
                    row.setBigDecimal(1, change.after().posted());
                    row.setBigDecimal(2, change.after().held());
                    row.setString(3, change.after().id().accountId());
                    row.setString(4, change.after().currency().name());
                    row.setBigDecimal(5, change.before().posted());
                    row.setBigDecimal(6, change.before().held());
                });
        return Arrays.stream(updated).flatMapToInt(Arrays::stream).sum();
    }

    private static List<Object[]> pairs(Set<AccountBalanceId> ids) {
        return ids.stream()
                .map(id -> new Object[] {id.accountId(), id.currency().name()})
                .toList();
    }
}
