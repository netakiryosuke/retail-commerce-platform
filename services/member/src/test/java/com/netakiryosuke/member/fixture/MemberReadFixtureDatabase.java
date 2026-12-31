package com.netakiryosuke.member.fixture;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.AbstractDataSource;

final class MemberReadFixtureDatabase {
    private static final Pattern FIXTURE_URL = Pattern.compile(
            "jdbc:postgresql://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/member_read_test");

    private MemberReadFixtureDatabase() {
    }

    static void requireFixtureUrl(String url) {
        fixturePort(url);
    }

    private static int fixturePort(String url) {
        Matcher matcher = FIXTURE_URL.matcher(url == null ? "" : url);
        if (!matcher.matches() || Integer.parseInt(matcher.group(1)) > 65535) {
            throw new IllegalArgumentException("専用のループバックfixture DB URLが必要です");
        }
        return Integer.parseInt(matcher.group(1));
    }

    static DataSource guarded(String url, String password, String token, String expectedServerAddress,
            int expectedServerPort, String expectedDataDirectory) {
        fixturePort(url);
        if (password == null || !password.matches("[0-9a-f]{48}")
                || token == null || !token.matches("[0-9a-f]{48}")
                || !Objects.equals(expectedServerAddress, "127.0.0.1")
                || expectedServerPort != fixturePort(url)
                || expectedDataDirectory == null || !expectedDataDirectory.startsWith("/")) {
            throw new IllegalArgumentException("使い捨てfixtureの認証情報と識別子が必要です");
        }
        return new GuardedDataSource(url, password, token, expectedServerAddress, expectedServerPort, expectedDataDirectory);
    }

    private static final class GuardedDataSource extends AbstractDataSource {
        private final String url;
        private final String password;
        private final String token;
        private final String expectedServerAddress;
        private final int expectedServerPort;
        private final String expectedDataDirectory;

        private GuardedDataSource(String url, String password, String token, String expectedServerAddress,
                int expectedServerPort, String expectedDataDirectory) {
            this.url = url;
            this.password = password;
            this.token = token;
            this.expectedServerAddress = expectedServerAddress;
            this.expectedServerPort = expectedServerPort;
            this.expectedDataDirectory = expectedDataDirectory;
        }

        @Override
        public Connection getConnection() throws SQLException {
            Properties properties = new Properties();
            properties.setProperty("user", "member_read_fixture");
            properties.setProperty("password", password);
            properties.setProperty("connectTimeout", "3");
            properties.setProperty("socketTimeout", "30");
            Connection connection = DriverManager.getConnection(url, properties);
            boolean verified = false;
            try {
                connection.setReadOnly(true);
                connection.setAutoCommit(false);
                verifyIdentity(connection);
                connection.rollback();
                connection.setAutoCommit(true);
                connection.setReadOnly(false);
                verified = true;
                return connection;
            } finally {
                if (!verified) {
                    connection.close();
                }
            }
        }

        @Override
        public Connection getConnection(String username, String suppliedPassword) throws SQLException {
            if (!Objects.equals(username, "member_read_fixture") || !Objects.equals(suppliedPassword, password)) {
                throw new SQLException("使い捨てfixture以外の接続資格情報は許可しません");
            }
            return getConnection();
        }

        private void verifyIdentity(Connection connection) throws SQLException {
            try (Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery("""
                            SELECT current_database(), current_user, session_user,
                                host(inet_server_addr()), inet_server_port(), current_schema(),
                                current_setting('data_directory'), EXISTS (
                                SELECT 1
                                FROM pg_catalog.pg_class AS relation
                                JOIN pg_catalog.pg_namespace AS namespace ON namespace.oid = relation.relnamespace
                                WHERE namespace.nspname = 'fixture_control'
                                  AND relation.relname = 'fixture_markers'
                                  AND relation.relkind = 'r'
                                  AND pg_get_userbyid(namespace.nspowner) = current_user
                                  AND pg_get_userbyid(relation.relowner) = current_user
                            )
                            """)) {
                boolean matching = result.next()
                        && Objects.equals(result.getString(1), "member_read_test")
                        && Objects.equals(result.getString(2), "member_read_fixture")
                        && Objects.equals(result.getString(3), "member_read_fixture")
                        && Objects.equals(result.getString(4), expectedServerAddress)
                        && result.getInt(5) == expectedServerPort
                        && Objects.equals(result.getString(6), "public")
                        && (expectedDataDirectory == null
                            || Objects.equals(result.getString(7), expectedDataDirectory))
                        && result.getBoolean(8);
                if (!matching || result.next()) {
                    throw new SQLException("使い捨てfixture DBの識別子が一致しません");
                }
            }
            try (Statement statement = connection.createStatement();
                    ResultSet marker = statement.executeQuery("SELECT marker FROM fixture_control.fixture_markers")) {
                if (!marker.next() || !Objects.equals(marker.getString(1), token) || marker.next()) {
                    throw new SQLException("使い捨てfixture DBの識別子が一致しません");
                }
            }
        }
    }
}
