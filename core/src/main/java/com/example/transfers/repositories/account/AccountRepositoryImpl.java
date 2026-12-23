package com.example.transfers.repositories.account;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.AccountNotFoundException;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.account.BalanceId;
import com.example.transfers.models.account.Holder;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountRepositoryImpl implements AccountRepository {

    private static final String SELECT_BALANCES =
            """
            SELECT account_id, currency, posted_balance, held_amount
            FROM balances
            WHERE account_id = :id
            """;

    private static final RowMapper<Balance> BALANCE = (row, rowNumber) -> new Balance(
            new BalanceId(row.getString("account_id"), Currency.valueOf(row.getString("currency"))),
            row.getBigDecimal("posted_balance"),
            row.getBigDecimal("held_amount"));

    private final JdbcClient jdbc;

    @Override
    public Account findById(String id) {
        List<Balance> balances = jdbc.sql(SELECT_BALANCES + "ORDER BY currency")
                .param("id", id)
                .query(BALANCE)
                .list();
        return jdbc.sql(
                        """
                        SELECT holder_name, holder_street, holder_postcode, holder_town, holder_country, bank
                        FROM accounts
                        WHERE id = :id AND kind = 'CUSTOMER'
                        """)
                .param("id", id)
                .query((row, rowNumber) -> new Account(
                        id,
                        new Holder(
                                row.getString("holder_name"),
                                row.getString("holder_street"),
                                row.getString("holder_postcode"),
                                row.getString("holder_town"),
                                row.getString("holder_country")),
                        Bank.valueOf(row.getString("bank")),
                        balances))
                .optional()
                .orElseThrow(() -> new AccountNotFoundException(id));
    }

    @Override
    public Balance findBalanceForUpdate(DbTransaction tx, BalanceId id) {
        return jdbc.sql(SELECT_BALANCES + "AND currency = :currency FOR UPDATE")
                .param("id", id.accountId())
                .param("currency", id.currency().name())
                .query(BALANCE)
                .single();
    }

    @Override
    public void updateBalance(DbTransaction tx, Balance balance) {
        jdbc.sql(
                        """
                        UPDATE balances SET posted_balance = :posted, held_amount = :held
                        WHERE account_id = :id AND currency = :currency
                        """)
                .param("posted", balance.posted())
                .param("held", balance.held())
                .param("id", balance.id().accountId())
                .param("currency", balance.currency().name())
                .update();
    }
}
