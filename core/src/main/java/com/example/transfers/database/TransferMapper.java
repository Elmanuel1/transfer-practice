package com.example.transfers.database;

import com.example.transfers.models.quote.QuoteRow;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SimplePropertyRowMapper;

/** Reads a transfer. Always together with its quote: a transfer has no meaning without it. */
public final class TransferMapper implements RowMapper<Transfer> {

    public static final String COLUMNS =
            """
            q.*, t.id AS transfer_id, t.quote_id, t.status, t.return_received, t.reason_code,
            t.exchange_rate AS used_exchange_rate, t.received_amount AS paid_amount,
            t.waiting_for, t.waiting_since, t.cancellation
            """;

    public static final String TABLES =
            """
            FROM transfers t
            JOIN quotes q ON q.id = t.quote_id
            """;

    public static final String SELECT = "SELECT " + COLUMNS + TABLES;

    private static final RowMapper<QuoteRow> QUOTE = new SimplePropertyRowMapper<>(QuoteRow.class);
    private static final RowMapper<TransferRow> TRANSFER = new SimplePropertyRowMapper<>(TransferRow.class);

    @Override
    public Transfer mapRow(ResultSet row, int rowNumber) throws SQLException {
        return TRANSFER.mapRow(row, rowNumber).toTransfer(QUOTE.mapRow(row, rowNumber).toQuote());
    }
}
