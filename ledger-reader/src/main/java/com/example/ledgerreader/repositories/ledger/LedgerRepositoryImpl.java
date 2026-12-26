package com.example.ledgerreader.repositories.ledger;

import com.example.ledgerreader.models.ledger.LedgerEntry;
import com.example.ledgerreader.models.ledger.Party;
import com.example.transfers.models.currency.Currency;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LedgerRepositoryImpl implements LedgerRepository {

    private static final RowMapper<LedgerEntry> ENTRY = (row, rowNumber) -> new LedgerEntry(
            row.getLong("id"),
            row.getString("product"),
            row.getString("client_id"),
            row.getObject("created_at", OffsetDateTime.class).toInstant(),
            row.getString("description"),
            row.getBigDecimal("amount"),
            Currency.valueOf(row.getString("currency")),
            new Party(
                    Optional.ofNullable(row.getString("name")),
                    Optional.ofNullable(row.getString("bank")),
                    Optional.ofNullable(row.getString("account_number"))));

    private final JdbcClient jdbc;

    @Override
    public List<LedgerEntry> findEntriesBefore(String accountId, long entryId, int limit) {
        return jdbc.sql(
                        """
                        SELECT entry.id, payment.product, payment.client_id, entry.created_at, entry.description, entry.amount,
                               entry.currency, other.name, other.bank, other.account_number
                        FROM ledger_entries entry
                        JOIN ledger_transactions payment ON payment.id = entry.ledger_transaction_id
                        JOIN accounts other ON other.id = entry.other_account_id
                        WHERE entry.account_id = :accountId
                          AND entry.id < :entryId
                        ORDER BY entry.id DESC
                        LIMIT :limit
                        """)
                .param("accountId", accountId)
                .param("entryId", entryId)
                .param("limit", limit)
                .query(ENTRY)
                .list();
    }
}
