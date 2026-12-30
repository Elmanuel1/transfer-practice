package com.example.transfers.database;

import com.example.transfers.exception.DatabaseUrlException;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;
import org.postgresql.Driver;

/** What the URL of a database may not do. */
public final class DatabaseUrl {

    private DatabaseUrl() {}

    /** Refuses a URL that would change one of these settings, such as a time limit, or bring a password into the log. */
    public static void requireSettings(String url, Properties settings) {
        Properties used = Driver.parseURL(url, settings);
        // The driver takes a user and a password before an @ for the name of the server or the database, and that name is in its
        // errors. After a ? in a password, the rest becomes the name of a setting.
        if (used == null || Stream.concat(
                        Stream.of(used.getProperty("PGHOST", ""), used.getProperty("PGDBNAME", "")), used.stringPropertyNames().stream())
                .anyMatch(name -> name.contains("@") || name.contains("%40"))) {
            throw new DatabaseUrlException();
        }
        // The driver prefers what the URL says.
        List<String> changed = settings.stringPropertyNames().stream()
                .filter(name -> !Objects.equals(used.getProperty(name), settings.getProperty(name)))
                .sorted()
                .toList();
        if (!changed.isEmpty()) {
            throw new DatabaseUrlException(changed);
        }
    }
}
