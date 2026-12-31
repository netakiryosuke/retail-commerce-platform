package com.netakiryosuke.mockpsp.infrastructure.repository;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

final class PspJdbcTransaction {
    private PspJdbcTransaction() {}

    static void require(DataSource dataSource, JdbcClient jdbcClient) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(dataSource)) {
            throw new IllegalStateException("PSP writes require transaction on the repository DataSource");
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            if (connection.getAutoCommit()) {
                throw new IllegalStateException("PSP writes require a non-autocommit connection");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("PSP transaction could not be verified", exception);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
        String isolation = jdbcClient.sql("SELECT current_setting('transaction_isolation')").query(String.class).single();
        if (!Objects.equals(isolation, "read committed")) {
            throw new IllegalStateException("PSP writes require READ COMMITTED");
        }
    }
}
