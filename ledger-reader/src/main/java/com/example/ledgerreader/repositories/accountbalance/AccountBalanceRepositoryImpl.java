package com.example.ledgerreader.repositories.accountbalance;

import com.example.ledgerreader.models.accountbalance.AccountBalance;
import com.example.transfers.models.currency.Currency;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.resilience.annotation.ConcurrencyLimit;
import org.springframework.resilience.annotation.ConcurrencyLimit.ThrottlePolicy;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class AccountBalanceRepositoryImpl implements AccountBalanceRepository {

    private final JdbcClient jdbc;

    @Override
    public List<AccountBalance> findAll(String accountId) {
        return jdbc.sql("SELECT currency, balance FROM balances WHERE account_id = :accountId ORDER BY currency")
                .param("accountId", accountId)
                .query((row, rowNumber) ->
                        new AccountBalance(Currency.valueOf(row.getString("currency")), row.getBigDecimal("balance"), Optional.empty()))
                .list();
    }

    // Money that waits left the customer for in_transit, and nothing of the same payment left in_transit since. The index
    // one_way_out_of_transit allows one way out, and one_movement_between_two_accounts one fee, so no amount counts twice.
    @Override
    @ConcurrencyLimit(limitString = "${ledger.reader.posted-reads}", policy = ThrottlePolicy.REJECT)
    public List<AccountBalance> findAllWithPosted(String accountId) {
        return jdbc.sql(
                        """
                        WITH waiting AS (
                            SELECT sent.currency, sent.amount + COALESCE(fee.amount, 0) AS amount
                            FROM ledger_entries entry
                            JOIN ledger_transactions sent
                              ON sent.id = entry.ledger_transaction_id
                             AND sent.from_account_id = entry.account_id
                             AND sent.to_account_id = 'in_transit'
                            LEFT JOIN ledger_transactions finished
                              ON finished.product = sent.product
                             AND finished.client_id = sent.client_id
                             AND finished.from_account_id = 'in_transit'
                            LEFT JOIN ledger_transactions fee
                              ON fee.product = sent.product
                             AND fee.client_id = sent.client_id
                             AND fee.from_account_id = sent.from_account_id
                             AND fee.to_account_id = 'fee_income'
                            WHERE entry.account_id = :accountId
                              AND entry.amount < 0
                              AND finished.id IS NULL
                        )
                        SELECT balances.currency, balances.balance AS available,
                               balances.balance + COALESCE(SUM(waiting.amount), 0) AS posted
                        FROM balances
                        LEFT JOIN waiting ON waiting.currency = balances.currency
                        WHERE balances.account_id = :accountId
                        GROUP BY balances.currency, balances.balance
                        ORDER BY balances.currency
                        """)
                .param("accountId", accountId)
                .query((row, rowNumber) -> new AccountBalance(
                        Currency.valueOf(row.getString("currency")), row.getBigDecimal("available"), Optional.of(row.getBigDecimal("posted"))))
                .list();
    }
}
