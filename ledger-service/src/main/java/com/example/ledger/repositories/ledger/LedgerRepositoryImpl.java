package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.LedgerAccount;
import com.example.ledger.models.ledger.LedgerRecords;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.Movement;
import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.RefusedTransaction;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LedgerRepositoryImpl implements LedgerRepository {

    private record Entry(String transactionId, LedgerEntry entry) {}

    private final JdbcClient jdbc;

    // The entries of a parent have the money as it was first moved or held, so they are read for every kind.
    @Override
    public LedgerRecords findByTransferIds(Set<String> transferIds) {
        Set<LedgerTransaction> transactions = jdbc.sql(
                        """
                        SELECT t.transfer_id, t.kind, source.account_id AS from_account, target.account_id AS to_account,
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
                        WHERE t.transfer_id = ANY (:transferIds)
                        """)
                .param("transferIds", transferIds.toArray(String[]::new))
                .query((row, rowNumber) -> {
                    Currency currency = Currency.valueOf(row.getString("currency"));
                    return LedgerTransaction.of(
                            LedgerTransactionKind.valueOf(row.getString("kind")),
                            row.getString("transfer_id"),
                            new Movement(
                                    LedgerAccount.of(row.getString("from_account"), currency),
                                    LedgerAccount.of(row.getString("to_account"), currency),
                                    row.getBigDecimal("amount"),
                                    row.getBigDecimal("fee"),
                                    currency));
                })
                .set();
        // Only the first request of a transfer can be refused. It is a hold or a move, so the primary key finds it.
        Map<String, RefusalReason> refusals = new HashMap<>();
        jdbc.sql("SELECT transfer_id, reason FROM refused_transactions WHERE id = ANY (:ids)")
                .param("ids", transferIds.stream()
                        .flatMap(id -> Stream.of(LedgerTransactionKind.HOLD, LedgerTransactionKind.MOVE).map(kind -> id + ":" + kind))
                        .toArray(String[]::new))
                .query(row -> {
                    refusals.put(row.getString("transfer_id"), RefusalReason.valueOf(row.getString("reason")));
                });
        return new LedgerRecords(transactions, refusals);
    }

    @Override
    public LedgerRecords findByTransferIdsForUpdate(DbTransaction tx, Set<String> transferIds) {
        // A statement of its own: a statement does not see what was committed while it waited. PostgreSQL sorts before it
        // calls a volatile function, so two batches lock in the same order.
        jdbc.sql(
                        """
                        SELECT pg_advisory_xact_lock(hashtextextended(id, 0))
                        FROM unnest(:transferIds) AS id
                        ORDER BY hashtextextended(id, 0)
                        """)
                .param("transferIds", transferIds.toArray(String[]::new))
                .query(row -> {});
        return findByTransferIds(transferIds);
    }

    @Override
    public void insertTransactions(DbTransaction tx, List<LedgerTransaction> transactions) {
        jdbc.sql(
                        """
                        INSERT INTO ledger_transactions (id, transfer_id, kind, parent_ledger_transaction_id)
                        SELECT * FROM unnest(:ids, :transferIds, :kinds, :parents)
                        """)
                .param("ids", transactions.stream().map(LedgerTransaction::id).toArray(String[]::new))
                .param("transferIds", transactions.stream().map(LedgerTransaction::transferId).toArray(String[]::new))
                .param("kinds", transactions.stream().map(transaction -> transaction.kind().name()).toArray(String[]::new))
                .param("parents", transactions.stream().map(transaction -> transaction.parent().map(LedgerTransaction::id).orElse(null)).toArray(String[]::new))
                .update();
        List<Entry> entries = transactions.stream()
                .flatMap(transaction -> transaction.entries().stream().map(entry -> new Entry(transaction.id(), entry)))
                .toList();
        jdbc.sql(
                        """
                        INSERT INTO ledger_entries (ledger_transaction_id, account_id, amount, currency)
                        SELECT * FROM unnest(:transactionIds, :accountIds, :amounts::numeric[], :currencies)
                        """)
                .param("transactionIds", entries.stream().map(Entry::transactionId).toArray(String[]::new))
                .param("accountIds", entries.stream().map(row -> row.entry().accountId()).toArray(String[]::new))
                .param("amounts", entries.stream().map(row -> row.entry().amount().toPlainString()).toArray(String[]::new))
                .param("currencies", entries.stream().map(row -> row.entry().currency().name()).toArray(String[]::new))
                .update();
    }

    @Override
    public void insertRefusals(DbTransaction tx, List<RefusedTransaction> refusals) {
        jdbc.sql(
                        """
                        INSERT INTO refused_transactions (id, transfer_id, reason)
                        SELECT * FROM unnest(:ids, :transferIds, :reasons)
                        """)
                .param("ids", refusals.stream().map(refusal -> refusal.transaction().id()).toArray(String[]::new))
                .param("transferIds", refusals.stream().map(refusal -> refusal.transaction().transferId()).toArray(String[]::new))
                .param("reasons", refusals.stream().map(refusal -> refusal.reason().name()).toArray(String[]::new))
                .update();
    }
}
