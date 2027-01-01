package com.netakiryosuke.inventory.test.support;

import java.sql.Connection;
import java.sql.SQLException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class GuardedInventoryFixtureDataSourceTest {
    @Test
    @DisplayName("公開アドレス・URL追加設定・別ユーザー・不正マーカーでは接続を試みない")
    void rejectsUnexpectedFixtureConfiguration() {
        // Given
        String marker = "a".repeat(64);
        String privateUrl = "jdbc:postgresql://172.18.0.2:5432/inventory";
        // When
        Throwable publicAddress = Assertions.catchThrowable(() -> GuardedInventoryFixtureDataSource.create(
                "jdbc:postgresql://8.8.8.8:5432/inventory", "inventory_app", "b".repeat(48), marker));
        Throwable additionalSettings = Assertions.catchThrowable(() -> GuardedInventoryFixtureDataSource.create(
                privateUrl + "?sslmode=disable", "inventory_app", "b".repeat(48), marker));
        Throwable wrongUser = Assertions.catchThrowable(() -> GuardedInventoryFixtureDataSource.create(
                privateUrl, "postgres", "b".repeat(48), marker));
        Throwable invalidMarker = Assertions.catchThrowable(() -> GuardedInventoryFixtureDataSource.create(
                privateUrl, "inventory_app", "b".repeat(48), "short-marker"));
        // Then
        Assertions.assertThat(publicAddress).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(additionalSettings).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(wrongUser).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(invalidMarker).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("別認証情報による接続入口を使用できない")
    void rejectsAlternateCredentials() {
        // Given
        GuardedInventoryFixtureDataSource fixture = GuardedInventoryFixtureDataSource.create(
                "jdbc:postgresql://172.18.0.2:5432/inventory", "inventory_app", "b".repeat(48), "a".repeat(64));

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.getConnection("postgres", "other"))
                .isInstanceOf(SQLException.class)
                .hasMessage("Explicit credential override is disabled for inventory fixtures").hasNoCause();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "INVENTORY_JDBC_TEST_ISOLATED", matches = "true")
    @DisplayName("実DBのマーカーが一致しない接続を使用前に閉じる")
    void rejectsIncorrectDatabaseMarker() {
        // Given
        String expectedMarker = System.getenv("INVENTORY_JDBC_TEST_MARKER");
        String wrongMarker = (expectedMarker.charAt(0) == 'a' ? "b" : "a") + expectedMarker.substring(1);
        GuardedInventoryFixtureDataSource wrong = GuardedInventoryFixtureDataSource.create(
                System.getenv("INVENTORY_JDBC_TEST_URL"), System.getenv("INVENTORY_JDBC_TEST_USER"),
                System.getenv("INVENTORY_JDBC_TEST_PASSWORD"), wrongMarker);
        // When
        Throwable failure = Assertions.catchThrowable(() -> {
            try (Connection connection = wrong.getConnection()) {
                Assertions.fail("Mismatched fixture connection was accepted");
            }
        });
        // Then
        Assertions.assertThat(failure).isInstanceOf(SQLException.class)
                .hasMessage("Isolated inventory fixture could not be verified")
                .hasNoCause();
        Assertions.assertThat(failure.getSuppressed()).isEmpty();
    }
}
