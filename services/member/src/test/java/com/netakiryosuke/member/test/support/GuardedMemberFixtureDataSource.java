package com.netakiryosuke.member.test.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

public final class GuardedMemberFixtureDataSource extends AbstractDataSource {
    private static final Pattern FIXTURE_DATABASE_URL = Pattern.compile(
            "jdbc:postgresql://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/member");
    private static final Pattern PRIVATE_IPV4 = Pattern.compile(
            "[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}");
    private static final String TEST_USER = "member";
    private final DriverManagerDataSource target;
    private final String serverAddress;
    private final String marker;
    private final String applicationName;

    private GuardedMemberFixtureDataSource(DriverManagerDataSource target, String serverAddress, String marker,
            String applicationName) {
        this.target = target;
        this.serverAddress = serverAddress;
        this.marker = marker;
        this.applicationName = applicationName;
    }

    public static GuardedMemberFixtureDataSource create(String url, String serverAddress, String username,
            String password, String marker) {
        Matcher match = FIXTURE_DATABASE_URL.matcher(url == null ? "" : url);
        if (!match.matches() || Integer.parseInt(match.group(1)) <= 1024
                || Integer.parseInt(match.group(1)) > 65535 || Integer.parseInt(match.group(1)) == 5432
                || !Objects.equals(TEST_USER, username) || password == null || !password.matches("[0-9a-f]{48}")
                || marker == null || !marker.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid isolated member fixture configuration");
        }
        if (serverAddress == null || !PRIVATE_IPV4.matcher(serverAddress).matches() || !isPrivateIpv4(serverAddress)) {
            throw new IllegalArgumentException("Member fixture requires a private Compose IPv4 address");
        }
        String applicationName = "member-it-" + UUID.randomUUID();
        DriverManagerDataSource target = new DriverManagerDataSource(url, username, password);
        Properties properties = new Properties();
        properties.setProperty("ApplicationName", applicationName);
        target.setConnectionProperties(properties);
        return new GuardedMemberFixtureDataSource(target, serverAddress, marker, applicationName);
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
            connection = target.getConnection();
            boolean matches;
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT current_database() = 'member' AND current_user = 'member'
                        AND session_user = 'member' AND current_schema() = 'public' AND current_setting('application_name') = ?
                        AND inet_server_addr() = CAST(? AS inet) AND inet_server_port() = 5432
                        AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND
                            NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
                        AND (SELECT COUNT(*) FROM public.flyway_schema_history) = 3
                        AND (SELECT COUNT(*) FROM public.flyway_schema_history
                            WHERE success AND installed_by = current_user AND (
                                (version = '1' AND script = 'V1__create_member_schema.sql')
                                OR (version = '2' AND script = 'V2__register_members.sql')
                                OR (version = '3' AND script = 'V3__constrain_member_fields.sql'))) = 3
                        AND (SELECT COUNT(*) FROM public.member_ci_fixture_guard) = 1
                        AND EXISTS (SELECT 1 FROM public.member_ci_fixture_guard WHERE marker = ?)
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
            throw new SQLException("Isolated member fixture could not be verified");
        }
        return connection;
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLException("Explicit credential override is disabled for member fixtures");
    }
}
