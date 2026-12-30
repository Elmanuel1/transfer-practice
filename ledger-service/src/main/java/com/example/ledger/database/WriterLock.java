package com.example.ledger.database;

import com.example.ledger.exception.WriterLockLostException;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.time.Duration;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Proof that this instance is the writer. Nothing can be saved without it. Closing it ends the connection and frees the lock. */
@Slf4j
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
        return database.inTransaction(tx -> {
            // In a statement of its own, so that what the work reads is from after it. Another connection is refused, also
            // when a pooler has given two instances the lock through one shared connection.
            if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, lock))) {
                isLost = true;
                throw new WriterLockLostException();
            }
            return work.apply(tx);
        });
    }

    /** Asks the database. Once the lock is lost, it stays lost. */
    public boolean isHeld() {
        if (!isLost) {
            try {
                isLost = !Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) open -> open.isValid((int) answerTimeout.toSeconds())));
            } catch (CannotGetJdbcConnectionException closed) {
                log.info("The driver has closed the connection of the writer already", closed);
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
