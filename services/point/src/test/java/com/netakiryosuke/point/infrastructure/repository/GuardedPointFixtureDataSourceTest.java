package com.netakiryosuke.point.infrastructure.repository;

import java.sql.SQLException;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GuardedPointFixtureDataSourceTest {
    private static final String MARKER = "a".repeat(64);
    private static final String PRIVATE_URL = "jdbc:postgresql://172.18.0.2:5432/point";

    @Test
    @DisplayName("隔離ComposeのIPv4以外や任意DBへの接続設定を接続前に拒否する")
    void rejectsUnsafeConnectionConfiguration() {
        // Given
        List<String> unsafe = List.of("jdbc:postgresql://192.0.2.1:5432/point",
                "jdbc:postgresql://127.0.0.1:5432/point",
                "jdbc:postgresql://db:5432/point",
                "jdbc:postgresql://172.18.0.2:5432/other",
                PRIVATE_URL + "?user=other");

        // When・Then
        for (String url : unsafe) {
            Assertions.assertThatThrownBy(() -> GuardedPointFixtureDataSource.create(url, "point_app", "fixture", MARKER))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        Assertions.assertThatThrownBy(() -> GuardedPointFixtureDataSource.create(PRIVATE_URL, "point_app", "fixture", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("明示的な認証情報上書き接続はDBへ接続せず固定メッセージで拒否する")
    void rejectsExplicitCredentialOverride() {
        // Given
        GuardedPointFixtureDataSource dataSource = GuardedPointFixtureDataSource.create(
                PRIVATE_URL, "point_app", "fixture", MARKER);

        // When・Then
        Assertions.assertThatThrownBy(() -> dataSource.getConnection("other", "other"))
                .isInstanceOf(SQLException.class).hasMessage("Explicit credential override is disabled for Point fixtures");
    }
}
