package com.example.transfers.repositories.ledger;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.PostedEntry;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LedgerRepositoryImpl implements LedgerRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    @Override
    public void insertAll(DbTransaction tx, List<LedgerTransaction> transactions) {
        batch.batchUpdate(
                """
                INSERT INTO ledger_transactions (id, transfer_id, kind, resolves_id)
                VALUES (?, ?, ?, ?)
                """,
                transactions.stream()
                        .map(transaction -> new Object[] {
                            transaction.id(),
                            transaction.transferId(),
                            transaction.kind().name(),
                            transaction.parentLedgerTransactionId()
                        })
                        .toList());
        batch.batchUpdate(
                "INSERT INTO ledger_entries (ledger_transaction_id, account_id, amount, currency) VALUES (?, ?, ?, ?)",
                transactions.stream()
                        .flatMap(transaction -> transaction.entries().stream().map(entry -> new Object[] {
                            transaction.id(), entry.accountId(), entry.amount(), entry.currency().name()
                        }))
                        .toList());
    }

    @Override
    public List<PostedEntry> findPostedByAccountIdNewestFirst(String accountId) {
        return jdbc.sql(
                        """
                        SELECT t.transfer_id, e.amount, e.currency
                        FROM ledger_entries e
                        JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                        WHERE e.account_id = :accountId AND t.kind IN ('POST', 'REVERSE', 'MOVE')
                        ORDER BY e.id DESC
                        """)
                .param("accountId", accountId)
                .query((row, rowNumber) -> {
                    Currency currency = Currency.valueOf(row.getString("currency"));
                    return new PostedEntry(
                            row.getString("transfer_id"), currency.exact(row.getBigDecimal("amount")), currency);
                })
                .list();
    }
}
