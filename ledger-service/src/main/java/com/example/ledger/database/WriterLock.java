package com.example.ledger.database;

import com.example.ledger.exception.WriterLockLostException;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.CommitNotConfirmedException;
import java.sql.SQLWarning;
import java.time.Duration;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Proof that this instance is the writer. Nothing can be saved without it. Closing it ends the connection and frees the lock. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class WriterLock implements AutoCloseable {

    private final WriterConnection connection;
    private final JdbcTemplate jdbc;
    private final Database database;
    private final long lock;
    private final Duration answerTimeout;
    private boolean isLost;

    /** When it throws, {@link #isHeld} says whether this instance is still the writer. */
    public <T> T commit(Function<DbTransaction, T> work) {
        T saved = database.inTransaction(tx -> {
            // In a statement of its own, so that what the work reads is from after it. Another connection is refused, also
            // when a pooler has given two instances the lock through one shared connection.
            if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, lock))) {
                isLost = true;
                throw new WriterLockLostException();
            }
            T result = work.apply(tx);
            // An older warning, such as one from connecting, says nothing about the commit.
            jdbc.execute((ConnectionCallback<@Nullable Void>) open -> {
                open.clearWarnings();
                return null;
            });
            return result;
        });
        SQLWarning warning = jdbc.execute((ConnectionCallback<@Nullable SQLWarning>) open -> open.getWarnings());
        if (warning != null) {
            throw new CommitNotConfirmedException(warning);
        }
        return saved;
    }

    /** Asks the database. Once the lock is lost, it stays lost. */
    public boolean isHeld() {
        if (!isLost) {
            try {
                isLost = !Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) open -> open.isValid((int) answerTimeout.toSeconds())));
            } catch (CannotGetJdbcConnectionException _) {
                // The driver has closed the connection already.
                isLost = true;
            }
        }
        return !isLost;
    }

    @Override
    public void close() {
        connection.close();
    }
}
