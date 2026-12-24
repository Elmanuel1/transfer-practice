package com.example.ledger.database;

import com.example.ledger.database.Watchdog.Watch;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.exception.WriterLockLostException.Reason;
import com.example.transfers.database.Committed;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.sql.SQLWarning;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Proof that this copy is the writer. Nothing can be saved without it. Closing it ends the connection and frees the lock. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class WriterLock implements AutoCloseable {

    private final WriterConnection connection;
    private final JdbcTemplate jdbc;
    private final Database database;
    private final long lock;
    private final String name;
    private final Watchdog watchdog = new Watchdog();
    private @Nullable Reason lost;

    /** When it throws, {@link #requireHeld} says whether this copy is still the writer. */
    public <T> Committed<T> commit(Function<DbTransaction, T> work) {
        try (Watch _ = jdbc.execute((ConnectionCallback<Watch>) open -> watchdog.watch(open, name))) {
            Committed<T> committed = database.commit(tx -> {
                // In a statement of its own, so that what the work reads is from after it. Another connection is refused, also
                // when a pooler has given two copies the lock through one shared connection.
                if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, lock))) {
                    lost = Reason.ANOTHER_CONNECTION_HAS_THE_LOCK;
                    requireHeld();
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
                lost = Reason.COMMIT_WITH_A_WARNING;
                requireHeld();
            }
            return committed;
        }
    }

    /** Asks the database, unless the lock is known to be lost. */
    public void requireHeld() {
        if (lost == null
                && !Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) open -> open.isValid(1)))) {
            lost = Reason.CONNECTION_LOST;
        }
        if (lost != null) {
            throw new WriterLockLostException(lost);
        }
    }

    @Override
    public void close() {
        watchdog.close();
        connection.close();
        CutSocketFactory.forget(name);
    }
}
