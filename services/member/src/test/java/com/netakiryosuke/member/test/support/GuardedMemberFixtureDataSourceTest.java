package com.netakiryosuke.member.test.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Objects;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class GuardedMemberFixtureDataSourceTest {
    private static final String URL = "jdbc:postgresql://127.0.0.1:15432/member";
    private static final String ADDRESS = "172.18.0.2";
    private static final String MARKER = "a".repeat(64);
    private static final String PASSWORD = "b".repeat(48);

    @Test
    @DisplayName("許可済み形式以外のURL・接続先・認証情報・マーカーは接続前に拒否する")
    void rejectsUnexpectedFixtureConfiguration() {
        // Given
        String[] invalidUrls = {
            "jdbc:postgresql://8.8.8.8:15432/member", "jdbc:postgresql://localhost:15432/member",
            URL + "?sslmode=disable", "jdbc:postgresql://127.0.0.1:15432/other",
            "jdbc:postgresql://127.0.0.1:5432/member",
            "jdbc:postgresql://127.0.0.1:0/member", "jdbc:postgresql://127.0.0.1:65536/member"
        };

        // When・Then
        for (String invalidUrl : invalidUrls) {
            Assertions.assertThatThrownBy(() -> GuardedMemberFixtureDataSource.create(
                    invalidUrl, ADDRESS, "member", PASSWORD, MARKER)).isInstanceOf(IllegalArgumentException.class);
        }
        Assertions.assertThatThrownBy(() -> GuardedMemberFixtureDataSource.create(
                URL, "8.8.8.8", "member", PASSWORD, MARKER)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> GuardedMemberFixtureDataSource.create(
                URL, ADDRESS, "postgres", PASSWORD, MARKER)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> GuardedMemberFixtureDataSource.create(
                URL, ADDRESS, "member", "", MARKER)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> GuardedMemberFixtureDataSource.create(
                URL, ADDRESS, "member", PASSWORD, null)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> GuardedMemberFixtureDataSource.create(
                URL, ADDRESS, "member", PASSWORD, "short-marker")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("認証情報を指定する別接続入口を無条件で拒否する")
    void rejectsExplicitCredentials() {
        // Given
        GuardedMemberFixtureDataSource fixture = GuardedMemberFixtureDataSource.create(
                URL, ADDRESS, "member", PASSWORD, MARKER);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.getConnection("postgres", "other"))
                .isInstanceOf(SQLException.class)
                .hasMessage("Explicit credential override is disabled for member fixtures")
                .hasNoCause();
        Assertions.assertThatThrownBy(() -> fixture.unwrap(DriverManagerDataSource.class))
                .isInstanceOf(SQLException.class);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MEMBER_JDBC_TEST_ISOLATED", matches = "true")
    @DisplayName("実DBでマーカー不一致の物理接続を使用前に閉じる")
    void rejectsIncorrectDatabaseMarker() {
        // Given
        String expectedMarker = System.getenv("MEMBER_JDBC_TEST_MARKER");
        String wrongMarker = (expectedMarker.charAt(0) == 'a' ? "b" : "a") + expectedMarker.substring(1);
        GuardedMemberFixtureDataSource fixture = GuardedMemberFixtureDataSource.create(
                System.getenv("MEMBER_JDBC_TEST_URL"), System.getenv("MEMBER_JDBC_TEST_ADDRESS"),
                System.getenv("MEMBER_JDBC_TEST_USER"), System.getenv("MEMBER_JDBC_TEST_PASSWORD"), wrongMarker);

        // When
        Throwable failure = Assertions.catchThrowable(() -> {
            try (Connection connection = fixture.getConnection()) {
                Assertions.fail("Mismatched fixture connection was accepted");
            }
        });

        // Then
        Assertions.assertThat(failure).isInstanceOf(SQLException.class)
                .hasMessage("Isolated member fixture could not be verified").hasNoCause();
        Assertions.assertThat(failure.getSuppressed()).isEmpty();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MEMBER_JDBC_TEST_ISOLATED", matches = "true")
    @DisplayName("正しいマーカーでもDB実アドレスが違う物理接続を拒否する")
    void rejectsUnexpectedServerAddress() {
        // Given
        String address = System.getenv("MEMBER_JDBC_TEST_ADDRESS");
        String wrongAddress = Objects.equals("10.0.0.1", address) ? "10.0.0.2" : "10.0.0.1";
        GuardedMemberFixtureDataSource fixture = GuardedMemberFixtureDataSource.create(
                System.getenv("MEMBER_JDBC_TEST_URL"), wrongAddress,
                System.getenv("MEMBER_JDBC_TEST_USER"), System.getenv("MEMBER_JDBC_TEST_PASSWORD"),
                System.getenv("MEMBER_JDBC_TEST_MARKER"));

        // When
        Throwable failure = Assertions.catchThrowable(() -> {
            try (Connection connection = fixture.getConnection()) {
                Assertions.fail("Unexpected fixture server was accepted");
            }
        });

        // Then
        Assertions.assertThat(failure).isInstanceOf(SQLException.class)
                .hasMessage("Isolated member fixture could not be verified").hasNoCause();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MEMBER_JDBC_TEST_ISOLATED", matches = "true")
    @DisplayName("正しいfixtureの異なる物理接続はそれぞれ検証を通過する")
    void obtainsIndependentVerifiedConnections() throws SQLException {
        // Given
        GuardedMemberFixtureDataSource fixture = GuardedMemberFixtureDataSource.create(
                System.getenv("MEMBER_JDBC_TEST_URL"), System.getenv("MEMBER_JDBC_TEST_ADDRESS"),
                System.getenv("MEMBER_JDBC_TEST_USER"), System.getenv("MEMBER_JDBC_TEST_PASSWORD"),
                System.getenv("MEMBER_JDBC_TEST_MARKER"));

        // When
        try (Connection first = fixture.getConnection(); Connection second = fixture.getConnection()) {
            // Then
            Assertions.assertThat(backendPid(first)).isNotEqualTo(backendPid(second));
        }
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT pg_backend_pid()")) {
            if (!result.next()) {
                throw new SQLException("Fixture backend identity missing");
            }
            return result.getInt(1);
        }
    }
}
