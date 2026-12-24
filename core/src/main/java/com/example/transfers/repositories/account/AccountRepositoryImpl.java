package com.example.transfers.repositories.account;

import com.example.transfers.exception.AccountNotFoundException;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.user.User;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountRepositoryImpl implements AccountRepository {

    private final JdbcClient jdbc;

    @Override
    public Account findById(String id) {
        List<Currency> currencies = jdbc.sql("SELECT currency FROM balances WHERE account_id = :id ORDER BY currency")
                .param("id", id)
                .query((row, rowNumber) -> Currency.valueOf(row.getString("currency")))
                .list();
        return jdbc.sql(
                        """
                        SELECT u.id, u.name, u.street, u.postcode, u.town, u.country, a.bank
                        FROM accounts a
                        JOIN users u ON u.id = a.user_id
                        WHERE a.id = :id
                        """)
                .param("id", id)
                .query((row, rowNumber) -> new Account(
                        id,
                        new User(
                                row.getString("id"),
                                row.getString("name"),
                                row.getString("street"),
                                row.getString("postcode"),
                                row.getString("town"),
                                row.getString("country")),
                        Bank.valueOf(row.getString("bank")),
                        currencies))
                .optional()
                .orElseThrow(() -> new AccountNotFoundException(id));
    }
}
