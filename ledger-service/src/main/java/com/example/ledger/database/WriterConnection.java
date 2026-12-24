package com.example.ledger.database;

import com.example.ledger.config.WriterTimeLimits;
import com.example.ledger.exception.DatabaseUrlException;
import com.example.ledger.exception.NoWriterConnectionException;
import com.example.transfers.database.Database;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.postgresql.Driver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;

/** The one connection that all repositories of this app use. The lock belongs to it, so only the writer can save. */
@Component
public class WriterConnection extends AbstractDataSource {

    /** The same in every copy, so that PostgreSQL gives the lock to one of them. */
    private static final long LOCK = 7001;

    private static final long ASK_AGAIN_MILLIS = 100;

    // A commit waits for the copy of the database, whatever its default is.
    // PostgreSQL says when a wait for the copy was cancelled, also where warnings are switched off.
    // It ends the connection of a dead machine after about 6 seconds, and so frees the lock.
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
            SET idle_session_timeout = %d;
            SET idle_in_transaction_session_timeout = %d
            """;

    private final Properties properties = new Properties();
    private final DriverManagerDataSource server;
    private final WriterTimeLimits limits;
    private final long lock;
    private volatile @Nullable SingleConnectionDataSource open;

    @Autowired
    public WriterConnection(DataSourceProperties settings, WriterTimeLimits limits) {
        this(settings, limits, LOCK);
    }

    /** Only a test needs another lock, to have two writers at once. */
    WriterConnection(DataSourceProperties settings, WriterTimeLimits limits, long lock) {
        properties.setProperty("ApplicationName", "ledger-writer");
        properties.setProperty("connectTimeout", "2");
        // In seconds. An answer that takes longer is lost, and so is the connection.
        properties.setProperty("socketTimeout", "5");
        // In milliseconds. The driver uses these in place of the one above while it asks for encryption. Zero has no limit.
        properties.setProperty("sslResponseTimeout", "5000");
        properties.setProperty("gssResponseTimeout", "5000");
        properties.setProperty("socketFactory", CutSocketFactory.class.getName());
        // A copy of the database gives out locks too, but cannot save.
        properties.setProperty("targetServerType", "primary");
        properties.setProperty("readOnly", "false");
        // The detail of an error has the whole row, and so the name and account number of a person.
        properties.setProperty("logServerErrorDetail", "false");
        // Each connection gets its own later. An empty one would not show that the URL has an empty one.
        properties.setProperty("socketFactoryArg", UUID.randomUUID().toString());
        String url = settings.determineUrl();
        // The driver prefers what the URL says. It takes a user and a password before an @ for the name of the server, and
        // that name is in its errors.
        Properties used = Driver.parseURL(url, properties);
        if (used == null || url.matches("jdbc:postgresql://[^/?]*@.*")) {
            throw new DatabaseUrlException();
        }
        List<String> changed = properties.stringPropertyNames().stream()
                .filter(name -> !Objects.equals(used.getProperty(name), properties.getProperty(name)))
                .sorted()
                .toList();
        if (!changed.isEmpty()) {
            throw new DatabaseUrlException(changed);
        }
        server = new DriverManagerDataSource(url, properties);
        server.setUsername(settings.determineUsername());
        server.setPassword(settings.determinePassword());
        this.limits = limits;
        this.lock = lock;
    }

    /** Opens the connection, and returns when this copy is the writer. */
    public WriterLock waitForLock() throws InterruptedException {
        String name = UUID.randomUUID().toString();
        properties.setProperty("socketFactoryArg", name);
        boolean taken = false;
        try {
            open = new SingleConnectionDataSource(DataSourceUtils.getConnection(server), true);
            JdbcTemplate jdbc = new JdbcTemplate(this);
            long idle = limits.idleTimeout().toMillis();
            jdbc.execute(SETTINGS.formatted(
                    limits.lockTimeout().toMillis(), limits.statementTimeout().toMillis(), idle, idle));
            while (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, lock))) {
                Thread.sleep(ASK_AGAIN_MILLIS);
            }
            taken = true;
            return new WriterLock(this, jdbc, new Database(new JdbcTransactionManager(this)), lock, name);
        } finally {
            if (!taken) {
                close();
                CutSocketFactory.forget(name);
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
