package com.example.ledgerreader.config;

import com.example.ledgerreader.exception.DatabaseSettingsException;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.stereotype.Component;

/** Refuses settings that would let a slow read take all connections. */
@Component
class DatabaseSettingsCheck {

    DatabaseSettingsCheck(HikariDataSource database, ReaderProperties properties) {
        if (properties.postedReads() >= database.getMaximumPoolSize()) {
            throw new DatabaseSettingsException();
        }
    }
}
