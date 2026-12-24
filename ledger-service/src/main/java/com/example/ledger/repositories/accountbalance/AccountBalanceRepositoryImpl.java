package com.example.ledger.repositories.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.Columns;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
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
            SELECT b.account_id, b.currency, b.posted_balance, b.held_amount
            FROM unnest(:accountIds, :currencies) AS wanted (account_id, currency)
            JOIN balances b ON b.account_id = wanted.account_id AND b.currency = wanted.currency::char(3)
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
                .param("accountIds", Columns.of(ids, AccountBalanceId::accountId))
                .param("currencies", Columns.of(ids, AccountBalanceId::currency))
                .query(BALANCE)
                .list();
    }

    @Override
    public List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(FIND + "ORDER BY b.account_id, b.currency FOR UPDATE OF b")
                .param("accountIds", Columns.of(ids, AccountBalanceId::accountId))
                .param("currencies", Columns.of(ids, AccountBalanceId::currency))
                .query(BALANCE)
                .list();
    }

    @Override
    public int updateAll(DbTransaction tx, List<BalanceChange> changes) {
        if (changes.isEmpty()) {
            return 0;
        }
        return jdbc.sql(
                        """
                        UPDATE balances b
                        SET posted_balance = change.posted::numeric, held_amount = change.held::numeric
                        FROM unnest(:accountIds, :currencies, :posted, :held, :postedBefore, :heldBefore)
                          AS change (account_id, currency, posted, held, posted_before, held_before)
                        WHERE b.account_id = change.account_id
                          AND b.currency = change.currency::char(3)
                          AND b.posted_balance = change.posted_before::numeric
                          AND b.held_amount = change.held_before::numeric
                        """)
                .param("accountIds", Columns.of(changes, change -> change.after().id().accountId()))
                .param("currencies", Columns.of(changes, change -> change.after().currency()))
                .param("posted", Columns.of(changes, change -> change.after().posted()))
                .param("held", Columns.of(changes, change -> change.after().held()))
                .param("postedBefore", Columns.of(changes, change -> change.before().posted()))
                .param("heldBefore", Columns.of(changes, change -> change.before().held()))
                .update();
    }
}
