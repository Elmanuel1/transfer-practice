package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.LedgerAccount;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.LedgerTransactions;
import com.example.ledger.models.ledger.Movement;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LedgerRepositoryImpl implements LedgerRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    // The entries of a parent have the money as it was first moved or held, so they are read for every kind.
    @Override
    public List<LedgerTransaction> findAllByTransferIdForUpdate(DbTransaction tx, String transferId) {
        // A statement of its own: a statement does not see what was committed while it waited.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:transferId, 0))")
                .param("transferId", transferId)
                .query(row -> {});
        return jdbc.sql(
                        """
                        SELECT t.kind, source.account_id AS from_account, target.account_id AS to_account,
                               target.amount, COALESCE(fee.amount, 0) AS fee, target.currency
                        FROM ledger_transactions t
                        JOIN ledger_entries source
                          ON source.ledger_transaction_id = COALESCE(t.parent_ledger_transaction_id, t.id)
                         AND source.amount < 0
                        JOIN ledger_entries target
                          ON target.ledger_transaction_id = source.ledger_transaction_id
                         AND target.amount > 0
                         AND target.account_id <> 'fee_income_' || target.currency
                        LEFT JOIN ledger_entries fee
                          ON fee.ledger_transaction_id = source.ledger_transaction_id
                         AND fee.account_id = 'fee_income_' || fee.currency
                        WHERE t.transfer_id = :transferId
                        """)
                .param("transferId", transferId)
                .query((row, rowNumber) -> {
                    Currency currency = Currency.valueOf(row.getString("currency"));
                    return LedgerTransaction.of(
                            LedgerTransactionKind.valueOf(row.getString("kind")),
                            transferId,
                            new Movement(
                                    LedgerAccount.of(row.getString("from_account"), currency),
                                    LedgerAccount.of(row.getString("to_account"), currency),
                                    row.getBigDecimal("amount"),
                                    row.getBigDecimal("fee"),
                                    currency));
                })
                .list();
    }

    // The first request is a hold or a move, so the primary key finds it.
    @Override
    public Optional<RefusalReason> findRefusalByTransferId(String transferId) {
        return jdbc.sql("SELECT DISTINCT reason FROM refused_transactions WHERE id IN (:hold, :move)")
                .param("hold", transferId + ":" + LedgerTransactionKind.HOLD)
                .param("move", transferId + ":" + LedgerTransactionKind.MOVE)
                .query(RefusalReason.class)
                .optional();
    }

    @Override
    public void insertAll(DbTransaction tx, LedgerTransactions transactions) {
        batch.batchUpdate(
                "INSERT INTO ledger_transactions (id, transfer_id, kind, parent_ledger_transaction_id) VALUES (?, ?, ?, ?)",
                transactions.all().stream()
                        .map(transaction -> new Object[] {
                            transaction.id(),
                            transaction.transferId(),
                            transaction.kind().name(),
                            transaction.parent().map(LedgerTransaction::id).orElse(null)
                        })
                        .toList());
        batch.batchUpdate(
                "INSERT INTO ledger_entries (ledger_transaction_id, account_id, amount, currency) VALUES (?, ?, ?, ?)",
                transactions.all().stream()
                        .flatMap(transaction -> transaction.entries().stream().map(entry -> new Object[] {
                            transaction.id(), entry.accountId(), entry.amount(), entry.currency().name()
                        }))
                        .toList());
    }

    @Override
    public void insertRefusal(DbTransaction tx, LedgerTransactions refused, RefusalReason reason) {
        batch.batchUpdate(
                "INSERT INTO refused_transactions (id, transfer_id, reason) VALUES (?, ?, ?)",
                refused.all().stream()
                        .map(transaction -> new Object[] {transaction.id(), transaction.transferId(), reason.name()})
                        .toList());
    }
}
