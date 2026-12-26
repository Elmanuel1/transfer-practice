package com.example.ledgerreader.config;

import com.example.ledgerreader.exception.DatabaseSettingsException;
import com.example.ledgerreader.exception.DatabaseSettingsException.Problem;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Objects;
import java.util.Properties;
import org.postgresql.Driver;
import org.springframework.stereotype.Component;

/** Refuses settings that would let a slow read take all connections, or a password reach the log. */
@Component
class DatabaseSettingsCheck {

    DatabaseSettingsCheck(HikariDataSource database, ReaderLimits limits) {
        String url = database.getJdbcUrl();
        Properties wanted = database.getDataSourceProperties();
        Properties used = Driver.parseURL(url, wanted);
        // The driver takes a user and a password before an @, or before %40, which is an @ too, for the name of the server or the
        // database, and such a name is in its errors.
        if (used == null || url.matches("jdbc:postgresql:[^?]*(@|%40).*")) {
            throw new DatabaseSettingsException(Problem.UNREADABLE_URL);
        }
        // The driver prefers what the URL says.
        if (!wanted.stringPropertyNames().stream().allMatch(name -> Objects.equals(used.getProperty(name), wanted.getProperty(name)))) {
            throw new DatabaseSettingsException(Problem.URL_CHANGES_SETTINGS);
        }
        if (limits.postedReads() >= database.getMaximumPoolSize()) {
            throw new DatabaseSettingsException(Problem.TOO_MANY_POSTED_READS);
        }
    }
}
