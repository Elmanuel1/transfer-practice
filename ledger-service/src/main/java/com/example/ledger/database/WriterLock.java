package com.example.ledger.database;

import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.exception.WriterLockLostException.Reason;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.sql.SQLWarning;
import java.time.Duration;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Proof that this instance is the writer. Nothing can be saved without it. Closing it ends the connection and frees the lock. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class WriterLock implements AutoCloseable {

    /** The general warning. PostgreSQL has no code of its own for a wait for the standby that someone cancels, and gives this one. */
    private static final String GENERAL_WARNING = "01000";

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
                throw new WriterLockLostException(Reason.ANOTHER_CONNECTION_HAS_THE_LOCK);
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
            isLost = true;
            Reason reason = GENERAL_WARNING.equals(warning.getSQLState())
                    ? Reason.MAYBE_NOT_ON_THE_STANDBY
                    : Reason.UNKNOWN_COMMIT_WARNING;
            throw new WriterLockLostException(reason, warning);
        }
        return saved;
    }

    /** Asks the database. Once the lock is lost, it stays lost. */
    public boolean isHeld() {
        if (!isLost) {
            isLost = !Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) open -> open.isValid((int) answerTimeout.toSeconds())));
        }
        return !isLost;
    }

    @Override
    public void close() {
        connection.close();
    }
}
