package com.netakiryosuke.core.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

public final class GuardedCoreFixtureDataSource extends DelegatingDataSource {
    private static final Pattern URL = Pattern.compile("jdbc:postgresql://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/core");
    private final int port;
    private final String marker;

    private GuardedCoreFixtureDataSource(DriverManagerDataSource target, int port, String marker) {
        super(target);
        this.port = port;
        this.marker = marker;
    }

    public static GuardedCoreFixtureDataSource create(String url, String user, String password, String marker) {
        Matcher match = URL.matcher(url == null ? "" : url);
        if (!match.matches() || !Objects.equals(user, "core_app") || password == null || password.isEmpty()
                || marker == null || !marker.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid isolated core fixture configuration");
        }
        int port = Integer.parseInt(match.group(1));
        if (port > 65535 || port == 5432) {
            throw new IllegalArgumentException("Core fixture requires a dedicated loopback port");
        }
        return new GuardedCoreFixtureDataSource(new DriverManagerDataSource(url, user, password), port, marker);
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection connection = null;
        boolean verified = false;
        try {
            connection = super.getConnection();
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT current_database() = 'core' AND current_user = 'core_app'
                        AND current_schema() = 'core' AND inet_server_addr() = CAST('127.0.0.1' AS inet)
                        AND inet_server_port() = ?
                        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
                            AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
                        AND (SELECT COUNT(*) FROM core.persistence_test_marker) = 1
                        AND EXISTS (SELECT 1 FROM core.persistence_test_marker WHERE token = ?)
                    """)) {
                statement.setInt(1, port);
                statement.setString(2, marker);
                try (ResultSet result = statement.executeQuery()) {
                    verified = result.next() && result.getBoolean(1);
                }
            }
        } catch (SQLException | RuntimeException ignored) {
            // JDBC例外には試験用認証情報や接続先が含まれる可能性があるため、外部に伝播させない。
            verified = false;
        } finally {
            if (!verified && connection != null) {
                try {
                    connection.close();
                } catch (SQLException | RuntimeException ignored) {
                }
            }
        }
        if (!verified) {
            throw new SQLException("Isolated core fixture could not be verified");
        }
        return connection;
    }

    @Override
    public Connection getConnection(String user, String password) throws SQLException {
        throw new SQLException("Explicit credential override is disabled for core fixtures");
    }
}
