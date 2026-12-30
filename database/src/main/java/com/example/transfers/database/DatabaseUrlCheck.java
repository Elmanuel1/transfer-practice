package com.example.transfers.database;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.stereotype.Component;

/** Checks the URL of an app with a pool of connections when it starts. */
@Component
public class DatabaseUrlCheck {

    DatabaseUrlCheck(HikariDataSource database) {
        DatabaseUrl.requireSettings(database.getJdbcUrl(), database.getDataSourceProperties());
    }
}
