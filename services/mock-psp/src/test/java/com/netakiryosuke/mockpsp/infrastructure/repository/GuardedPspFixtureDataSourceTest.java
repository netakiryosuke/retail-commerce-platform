package com.netakiryosuke.mockpsp.infrastructure.repository;

import java.sql.Connection;
import java.sql.SQLException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class GuardedPspFixtureDataSourceTest {
    @Test
    @DisplayName("公開アドレス・URL追加設定・別ユーザー・不正マーカーでは接続を試みない")
    void rejectsUnexpectedFixtureConfiguration() {
        // Given
        String marker = "a".repeat(64);
        String privateUrl = "jdbc:postgresql://172.18.0.2:5432/mock_psp";
        // When
        Throwable publicAddress = Assertions.catchThrowable(() -> GuardedPspFixtureDataSource.create(
                "jdbc:postgresql://8.8.8.8:5432/mock_psp", "mock_psp_app", "fixture", marker));
        Throwable additionalSettings = Assertions.catchThrowable(() -> GuardedPspFixtureDataSource.create(
                privateUrl + "?sslmode=disable", "mock_psp_app", "fixture", marker));
        Throwable wrongUser = Assertions.catchThrowable(() -> GuardedPspFixtureDataSource.create(
                privateUrl, "postgres", "fixture", marker));
        Throwable invalidMarker = Assertions.catchThrowable(() -> GuardedPspFixtureDataSource.create(
                privateUrl, "mock_psp_app", "fixture", "short-marker"));
        // Then
        Assertions.assertThat(publicAddress).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(additionalSettings).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(wrongUser).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(invalidMarker).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MOCK_PSP_JDBC_TEST_ISOLATED", matches = "true")
    @DisplayName("実DBのマーカーが一致しない接続を使用前に閉じる")
    void rejectsIncorrectDatabaseMarker() {
        // Given
        String expectedMarker = System.getenv("MOCK_PSP_JDBC_TEST_MARKER");
        String wrongMarker = (expectedMarker.charAt(0) == 'a' ? "b" : "a") + expectedMarker.substring(1);
        GuardedPspFixtureDataSource wrong = GuardedPspFixtureDataSource.create(
                System.getenv("MOCK_PSP_JDBC_TEST_URL"), System.getenv("MOCK_PSP_JDBC_TEST_USER"),
                System.getenv("MOCK_PSP_JDBC_TEST_PASSWORD"), wrongMarker);
        // When
        Throwable failure = Assertions.catchThrowable(() -> {
            try (Connection connection = wrong.getConnection()) {
                Assertions.fail("Mismatched fixture connection was accepted");
            }
        });
        // Then
        Assertions.assertThat(failure).isInstanceOf(SQLException.class)
                .hasMessage("Isolated PSP fixture could not be verified")
                .hasNoCause();
        Assertions.assertThat(failure.getSuppressed()).isEmpty();
    }
}
