package com.example.ledger.repositories.account;

import com.example.ledger.models.ledger.OutsideAccount;
import com.example.transfers.database.DbTransaction;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountRepositoryImpl implements AccountRepository {

    private final JdbcClient jdbc;

    @Override
    public Map<OutsideAccount, String> findIds(Set<OutsideAccount> accounts) {
        Map<OutsideAccount, String> ids = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT a.id, a.name, a.bank, a.account_number
                        FROM unnest(:names, :banks, :numbers) AS wanted (name, bank, account_number)
                        JOIN accounts a
                          ON a.bank = wanted.bank AND a.account_number = wanted.account_number AND a.name = wanted.name
                        """)
                .params(columnsOf(accounts))
                .query(row -> {
                    ids.put(
                            new OutsideAccount(row.getString("name"), row.getString("bank"), row.getString("account_number")),
                            row.getString("id"));
                });
        return ids;
    }

    @Override
    public void insertAll(DbTransaction tx, Set<OutsideAccount> accounts) {
        jdbc.sql(
                        """
                        INSERT INTO accounts (id, kind, name, bank, account_number)
                        SELECT 'outside_' || nextval('outside_account_number'), 'OUTSIDE', name, bank, account_number
                        FROM unnest(:names, :banks, :numbers) AS wanted (name, bank, account_number)
                        ON CONFLICT (bank, account_number, name) DO NOTHING
                        """)
                .params(columnsOf(accounts))
                .update();
    }

    private static Map<String, String[]> columnsOf(Set<OutsideAccount> accounts) {
        return Map.of(
                "names", accounts.stream().map(OutsideAccount::name).toArray(String[]::new),
                "banks", accounts.stream().map(OutsideAccount::bank).toArray(String[]::new),
                "numbers", accounts.stream().map(OutsideAccount::accountNumber).toArray(String[]::new));
    }
}
