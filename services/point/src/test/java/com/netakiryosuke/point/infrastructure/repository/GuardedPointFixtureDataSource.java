package com.netakiryosuke.point.infrastructure.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

final class GuardedPointFixtureDataSource extends DelegatingDataSource {
    private static final Pattern PRIVATE_DATABASE_URL = Pattern.compile(
            "jdbc:postgresql://([0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}):5432/point");
    private static final String TEST_USER = "point_app";
    private final String serverAddress;
    private final String marker;
    private final String applicationName;

    private GuardedPointFixtureDataSource(DriverManagerDataSource target, String serverAddress, String marker,
            String applicationName) {
        super(target);
        this.serverAddress = serverAddress;
        this.marker = marker;
        this.applicationName = applicationName;
    }

    static GuardedPointFixtureDataSource create(String url, String username, String password, String marker) {
        Matcher match = PRIVATE_DATABASE_URL.matcher(url == null ? "" : url);
        if (!match.matches() || !Objects.equals(TEST_USER, username) || password == null || password.isEmpty()
                || marker == null || !marker.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid isolated Point fixture configuration");
        }
        String address = match.group(1);
        if (!isPrivateIpv4(address)) {
            throw new IllegalArgumentException("Point fixture requires a private Compose IPv4 address");
        }
        String applicationName = "point-it-" + UUID.randomUUID();
        DriverManagerDataSource target = new DriverManagerDataSource(url, username, password);
        Properties properties = new Properties();
        properties.setProperty("ApplicationName", applicationName);
        target.setConnectionProperties(properties);
        return new GuardedPointFixtureDataSource(target, address, marker, applicationName);
    }

    private static boolean isPrivateIpv4(String address) {
        String[] octets = address.split("\\.");
        int first = Integer.parseInt(octets[0]);
        int second = Integer.parseInt(octets[1]);
        for (String octet : octets) {
            if (Integer.parseInt(octet) > 255 || (octet.length() > 1 && octet.startsWith("0"))) {
                return false;
            }
        }
        return first == 10 || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168);
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection connection = null;
        boolean verified = false;
        try {
            connection = super.getConnection();
            boolean matches;
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT current_database() = 'point' AND current_user = 'point_app'
                        AND current_schema() = 'point' AND current_setting('application_name') = ?
                        AND inet_server_addr() = CAST(? AS inet) AND inet_server_port() = 5432
                        AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
                            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
                        AND EXISTS (SELECT 1 FROM point.persistence_test_marker WHERE token = ?)
                    """)) {
                statement.setString(1, applicationName);
                statement.setString(2, serverAddress);
                statement.setString(3, marker);
                try (ResultSet result = statement.executeQuery()) {
                    matches = result.next() && result.getBoolean(1);
                }
            }
            verified = matches;
        } catch (SQLException | RuntimeException ignored) {
            // JDBC errors may contain fixture credentials or connection details.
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
            throw new SQLException("Isolated Point fixture could not be verified");
        }
        return connection;
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLException("Explicit credential override is disabled for Point fixtures");
    }
}
