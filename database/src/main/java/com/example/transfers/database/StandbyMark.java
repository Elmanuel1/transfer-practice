package com.example.transfers.database;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Gives a transaction that only reads something to commit. After a restart, PostgreSQL shows a commit that the standby does not
 * have yet, and only a commit waits for the standby.
 */
@Component
@RequiredArgsConstructor
public class StandbyMark {

    private final JdbcClient jdbc;

    public void insert(DbTransaction tx) {
        jdbc.sql("SELECT pg_logical_emit_message(true, 'standby-mark', '')").query(row -> {});
    }
}
