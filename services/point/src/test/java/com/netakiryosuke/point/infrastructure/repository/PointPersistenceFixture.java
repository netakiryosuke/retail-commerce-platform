package com.netakiryosuke.point.infrastructure.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class PointPersistenceFixture {
    final NamedParameterJdbcTemplate jdbcTemplate;
    final JdbcPointAccountRepository accountRepository;
    final JdbcPointMutationRepository mutationRepository;
    final TransactionTemplate transactionTemplate;

    PointPersistenceFixture() {
        this(System.getenv("POINT_JDBC_TEST_MARKER"));
    }

    PointPersistenceFixture(String marker) {
        String url = System.getenv("POINT_JDBC_TEST_URL");
        String user = System.getenv("POINT_JDBC_TEST_USER");
        String password = System.getenv("POINT_JDBC_TEST_PASSWORD");
        requireDisposableConfiguration(url, user, marker);
        String applicationName = "point-persistence-" + UUID.randomUUID();
        DriverManagerDataSource dataSource = new DisposableDataSource(url, user, password, marker, applicationName);
        jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        if (!Objects.equals(jdbcTemplate.getJdbcTemplate().queryForObject("SELECT 1", Integer.class), 1)) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not verified");
        }
        accountRepository = new JdbcPointAccountRepository(jdbcTemplate);
        mutationRepository = new JdbcPointMutationRepository(jdbcTemplate, accountRepository);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }

    private static void requireDisposableConfiguration(String url, String user, String marker) {
        if (marker == null || !marker.matches("[0-9a-f]{64}")
                || !Objects.equals(user, "point_app")
                || url == null || !url.matches("jdbc:postgresql://[0-9.]+:5432/point")) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not configured");
        }
        String address = url.substring("jdbc:postgresql://".length(), url.indexOf(":5432"));
        String[] octets = address.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
        }
        int[] values = new int[4];
        for (int index = 0; index < octets.length; index++) {
            if (!octets[index].matches("0|[1-9][0-9]{0,2}")) {
                throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
            }
            values[index] = Integer.parseInt(octets[index]);
            if (values[index] > 255) {
                throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
            }
        }
        if (!(values[0] == 10 || (values[0] == 172 && values[1] >= 16 && values[1] <= 31)
                || (values[0] == 192 && values[1] == 168))) {
            throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
        }
    }

    private static final class DisposableDataSource extends DriverManagerDataSource {
        private final String marker;
        private final String applicationName;

        private DisposableDataSource(String url, String user, String password, String marker, String applicationName) {
            super(url, user, password);
            this.marker = marker;
            this.applicationName = applicationName;
            Properties properties = new Properties();
            properties.setProperty("ApplicationName", applicationName);
            setConnectionProperties(properties);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return verifyDisposableConnection(super.getConnection());
        }

        @Override
        public Connection getConnection(String user, String password) throws SQLException {
            return verifyDisposableConnection(super.getConnection(user, password));
        }

        private Connection verifyDisposableConnection(Connection connection) throws SQLException {
            boolean verified = false;
            try {
                requireVerifiedIdentity(connection);
                verified = true;
                return connection;
            } catch (SQLException exception) {
                throw new SQLException("Disposable PostgreSQL fixture identity not verified", exception);
            } finally {
                if (!verified) {
                    connection.close();
                }
            }
        }

        private void requireVerifiedIdentity(Connection connection) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT current_user = 'point_app'
                        AND current_database() = 'point'
                        AND current_schema() = 'point'
                        AND current_setting('application_name') = ?
                        AND NOT (
                            SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                            FROM pg_roles WHERE rolname = current_user
                        )
                        AND EXISTS (
                            SELECT 1 FROM point.persistence_test_marker WHERE token = ?
                        )
                    """)) {
                statement.setString(1, applicationName);
                statement.setString(2, marker);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next() || !result.getBoolean(1)) {
                        throw new SQLException("Disposable PostgreSQL fixture identity not verified");
                    }
                }
            }
        }
    }
}
