package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LedgerRepositoryImpl implements LedgerRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    @Override
    public List<LedgerTransaction> findAllByIds(List<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc
                .sql(
                        """
                        SELECT t.id, t.transfer_id, t.kind, t.parent_ledger_transaction_id, e.account_id, e.amount, e.currency
                        FROM ledger_transactions t
                        JOIN ledger_entries e ON e.ledger_transaction_id = t.id
                        WHERE t.id IN (:ids)
                        """)
                .param("ids", ids)
                .query((row, rowNumber) -> {
                    Currency currency = Currency.valueOf(row.getString("currency"));
                    return new EntryRow(
                            new Header(
                                    row.getString("id"),
                                    row.getString("transfer_id"),
                                    LedgerTransactionKind.valueOf(row.getString("kind")),
                                    row.getString("parent_ledger_transaction_id"),
                                    currency),
                            new LedgerEntry(
                                    row.getString("account_id"), currency.exact(row.getBigDecimal("amount")), currency));
                })
                .list()
                .stream()
                .collect(Collectors.groupingBy(
                        EntryRow::header, Collectors.mapping(EntryRow::entry, Collectors.toList())))
                .entrySet()
                .stream()
                .map(found -> new LedgerTransaction(
                        found.getKey().id(),
                        found.getKey().transferId(),
                        found.getKey().kind(),
                        found.getKey().parentLedgerTransactionId(),
                        found.getKey().currency(),
                        found.getValue()))
                .toList();
    }

    @Override
    public Optional<RefusalReason> findRefusalByIds(List<String> ids) {
        return jdbc
                .sql("SELECT DISTINCT reason FROM refused_transactions WHERE id IN (:ids)")
                .param("ids", ids)
                .query(RefusalReason.class)
                .optional();
    }

    @Override
    public void insertAll(DbTransaction tx, List<LedgerTransaction> transactions) {
        batch.batchUpdate(
                "INSERT INTO ledger_transactions (id, transfer_id, kind, parent_ledger_transaction_id) VALUES (?, ?, ?, ?)",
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
    public void insertRefusal(DbTransaction tx, LedgerRequest request, RefusalReason reason) {
        batch.batchUpdate(
                "INSERT INTO refused_transactions (id, transfer_id, reason) VALUES (?, ?, ?)",
                request.transactionIds().stream()
                        .map(id -> new Object[] {id, request.transferId(), reason.name()})
                        .toList());
    }

    private record EntryRow(Header header, LedgerEntry entry) {}

    private record Header(
            String id, String transferId, LedgerTransactionKind kind, @Nullable String parentLedgerTransactionId, Currency currency) {}
}
