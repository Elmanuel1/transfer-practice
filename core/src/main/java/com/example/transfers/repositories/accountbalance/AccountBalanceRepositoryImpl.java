package com.example.transfers.repositories.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.currency.Currency;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountBalanceRepositoryImpl implements AccountBalanceRepository {

    private static final String SELECT =
            """
            SELECT account_id, currency, posted_balance, held_amount
            FROM balances
            WHERE account_id = :accountId
            """;

    private static final RowMapper<AccountBalance> BALANCE = (row, rowNumber) -> new AccountBalance(
            new AccountBalanceId(row.getString("account_id"), Currency.valueOf(row.getString("currency"))),
            row.getBigDecimal("posted_balance"),
            row.getBigDecimal("held_amount"));

    private final JdbcClient jdbc;

    @Override
    public List<AccountBalance> findByAccountId(String accountId) {
        return jdbc.sql(SELECT + "ORDER BY currency")
                .param("accountId", accountId)
                .query(BALANCE)
                .list();
    }

    @Override
    public AccountBalance findByIdForUpdate(DbTransaction tx, AccountBalanceId id) {
        return jdbc.sql(SELECT + "AND currency = :currency FOR UPDATE")
                .param("accountId", id.accountId())
                .param("currency", id.currency().name())
                .query(BALANCE)
                .single();
    }

    @Override
    public void update(DbTransaction tx, AccountBalance balance) {
        jdbc.sql(
                        """
                        UPDATE balances SET posted_balance = :posted, held_amount = :held
                        WHERE account_id = :accountId AND currency = :currency
                        """)
                .param("posted", balance.posted())
                .param("held", balance.held())
                .param("accountId", balance.id().accountId())
                .param("currency", balance.currency().name())
                .update();
    }
}
