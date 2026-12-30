package com.example.transfers.database;

import com.example.transfers.exception.DatabaseUrlException;
import com.example.transfers.exception.DatabaseUrlException.Problem;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;
import org.postgresql.Driver;
import org.springframework.stereotype.Component;

/** Refuses a URL that would take away a time limit, or bring a password into the log. */
@Component
public class DatabaseUrlCheck {

    DatabaseUrlCheck(HikariDataSource database) {
        Properties wanted = database.getDataSourceProperties();
        Properties used = Driver.parseURL(database.getJdbcUrl(), wanted);
        // The driver takes a user and a password before an @ for the name of the server or the database, and that name is in its
        // errors. After a ? in a password, the rest becomes the name of a setting.
        if (used == null || Stream.concat(
                        Stream.of(used.getProperty("PGHOST", ""), used.getProperty("PGDBNAME", "")), used.stringPropertyNames().stream())
                .anyMatch(name -> name.contains("@") || name.contains("%40"))) {
            throw new DatabaseUrlException(Problem.UNREADABLE);
        }
        // The driver prefers what the URL says.
        if (!wanted.stringPropertyNames().stream().allMatch(name -> Objects.equals(used.getProperty(name), wanted.getProperty(name)))) {
            throw new DatabaseUrlException(Problem.CHANGES_SETTINGS);
        }
    }
}
