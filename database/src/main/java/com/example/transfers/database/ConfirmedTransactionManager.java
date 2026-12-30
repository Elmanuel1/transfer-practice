package com.example.transfers.database;

import com.example.transfers.exception.CommitNotConfirmedException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLWarning;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.JdbcTransactionObjectSupport;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/**
 * Fails when PostgreSQL gives a warning with a commit. It does when someone cancels the wait for the standby, and the commit then
 * counts on the first server only.
 */
public class ConfirmedTransactionManager extends JdbcTransactionManager {

    public ConfirmedTransactionManager(DataSource dataSource) {
        super(dataSource);
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {
        Connection connection =
                ((JdbcTransactionObjectSupport) status.getTransaction()).getConnectionHolder().getConnection();
        try {
            // An older warning says nothing about the commit.
            connection.clearWarnings();
            super.doCommit(status);
            SQLWarning warning = connection.getWarnings();
            if (warning != null) {
                throw new CommitNotConfirmedException(warning);
            }
        } catch (SQLException failed) {
            throw translateException("commit", failed);
        }
    }
}
