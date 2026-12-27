package com.example.ledger.database;

import com.example.ledger.config.WriterTimeoutProperties;
import com.example.ledger.exception.DatabaseUrlException;
import com.example.ledger.exception.NoWriterConnectionException;
import com.example.transfers.database.Database;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.postgresql.Driver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;

/** The one connection that all repositories of this app use. The lock belongs to it, so only the writer can save. */
@Slf4j
@Component
public class WriterConnection extends AbstractDataSource {

    /** The same in every instance, so that PostgreSQL gives the lock to one of them. */
    private static final long LOCK = 7001;

    private static final long ASK_AGAIN_MILLIS = 100;

    // A commit waits for the standby, whatever its default is.
    // PostgreSQL says when a wait for the standby was cancelled, also where warnings are switched off.
    // It ends the connection of a dead machine after about 6 seconds, and so frees the lock. A save that takes too long ends it
    // too, also when the connection still looks alive.
    private static final String SETTINGS =
            """
            SET synchronous_commit = on;
            SET client_min_messages = warning;
            SET tcp_keepalives_idle = 3;
            SET tcp_keepalives_interval = 1;
            SET tcp_keepalives_count = 3;
            SET tcp_user_timeout = '6s';
            SET lock_timeout = %d;
            SET statement_timeout = %d;
            SET transaction_timeout = %d;
            SET idle_session_timeout = %d;
            SET idle_in_transaction_session_timeout = %d
            """;

    private final SimpleDriverDataSource server;
    private final WriterTimeoutProperties timeouts;
    private final long lock;
    private volatile @Nullable SingleConnectionDataSource open;

    @Autowired
    public WriterConnection(DataSourceProperties settings, WriterTimeoutProperties timeouts) {
        this(settings, timeouts, LOCK);
    }

    /** Only a test needs another lock, to have two writers at once. */
    WriterConnection(DataSourceProperties settings, WriterTimeoutProperties timeouts, long lock) {
        Properties properties = new Properties();
        properties.setProperty("ApplicationName", "ledger-writer");
        // These two are in seconds.
        properties.setProperty("connectTimeout", String.valueOf(timeouts.connectTimeout().toSeconds()));
        properties.setProperty("socketTimeout", String.valueOf(timeouts.answerTimeout().toSeconds()));
        // In milliseconds. The driver uses these in place of the one above while it asks for encryption.
        properties.setProperty("sslResponseTimeout", String.valueOf(timeouts.answerTimeout().toMillis()));
        properties.setProperty("gssResponseTimeout", String.valueOf(timeouts.answerTimeout().toMillis()));
        // A standby gives out locks too, but cannot save.
        properties.setProperty("targetServerType", "primary");
        properties.setProperty("readOnly", "false");
        // The detail of an error has the whole row, and so the name and account number of a person.
        properties.setProperty("logServerErrorDetail", "false");
        String url = settings.determineUrl();
        // The driver prefers what the URL says. It takes a user and a password before an @ for the name of the server or the
        // database, and that name is in its errors. After a ? in a password, the rest becomes the name of a setting.
        Properties used = Driver.parseURL(url, properties);
        if (used == null || Stream.concat(
                        Stream.of(used.getProperty("PGHOST", ""), used.getProperty("PGDBNAME", "")), used.stringPropertyNames().stream())
                .anyMatch(name -> name.contains("@") || name.contains("%40"))) {
            throw new DatabaseUrlException();
        }
        List<String> changed = properties.stringPropertyNames().stream()
                .filter(name -> !Objects.equals(used.getProperty(name), properties.getProperty(name)))
                .sorted()
                .toList();
        if (!changed.isEmpty()) {
            throw new DatabaseUrlException(changed);
        }
        server = settings.initializeDataSourceBuilder()
                .type(SimpleDriverDataSource.class)
                .build();
        server.setConnectionProperties(properties);
        this.timeouts = timeouts;
        this.lock = lock;
    }

    /** Opens the connection, and returns when this instance is the writer. */
    public WriterLock waitForLock() throws InterruptedException {
        boolean taken = false;
        try {
            open = new SingleConnectionDataSource(DataSourceUtils.getConnection(server), true);
            JdbcTemplate jdbc = new JdbcTemplate(this);
            long idle = timeouts.idleTimeout().toMillis();
            jdbc.execute(SETTINGS.formatted(
                    timeouts.lockTimeout().toMillis(), timeouts.statementTimeout().toMillis(), timeouts.transactionTimeout().toMillis(), idle, idle));
            boolean isSpare = false;
            while (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, lock))) {
                if (!isSpare) {
                    isSpare = true;
                    log.info("This instance is the spare: another connection has the writer lock");
                }
                Thread.sleep(ASK_AGAIN_MILLIS);
            }
            taken = true;
            return new WriterLock(this, jdbc, new Database(new JdbcTransactionManager(this)), lock, timeouts.answerTimeout());
        } finally {
            if (!taken) {
                close();
            }
        }
    }

    void close() {
        SingleConnectionDataSource last = open;
        open = null;
        if (last != null) {
            last.destroy();
        }
    }

    @Override
    public Connection getConnection() throws SQLException {
        SingleConnectionDataSource current = open;
        if (current == null) {
            throw new NoWriterConnectionException();
        }
        return current.getConnection();
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return getConnection();
    }
}
