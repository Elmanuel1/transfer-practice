package com.example.transfers.database;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Makes a transaction that only reads wait until the standby has what it read. After a restart, PostgreSQL shows a commit that
 * the standby does not have yet.
 */
@Component
@RequiredArgsConstructor
public class StandbyWait {

    private final JdbcClient jdbc;

    public void waitAtCommit(DbTransaction tx) {
        // PostgreSQL waits only for a transaction that wrote something. This writes to its log, and to no table.
        jdbc.sql("SELECT pg_logical_emit_message(true, 'standby-wait', '')").query(row -> {});
    }
}
