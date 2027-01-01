package com.netakiryosuke.core.support;

import java.sql.SQLException;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GuardedCoreFixtureDataSourceTest {
    @Test
    @DisplayName("専有ループバック以外の接続を接続前に拒否する")
    void rejectsUnsafeConfiguration() {
        // Given
        List<String> invalid = List.of("jdbc:postgresql://127.0.0.1:5432/core",
                "jdbc:postgresql://127.0.0.1:15432/other", "jdbc:postgresql://10.0.0.1:15432/core",
                "jdbc:postgresql://127.0.0.1:15432/core?user=other");

        // When・Then
        for (String url : invalid) {
            Assertions.assertThatThrownBy(() -> GuardedCoreFixtureDataSource.create(url,
                    "core_app", "fixture", "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("認証情報上書きの接続を拒否する")
    void rejectsCredentialOverride() {
        // Given
        GuardedCoreFixtureDataSource dataSource = GuardedCoreFixtureDataSource.create(
                "jdbc:postgresql://127.0.0.1:15432/core", "core_app", "fixture", "a".repeat(64));

        // When・Then
        Assertions.assertThatThrownBy(() -> dataSource.getConnection("other", "other"))
                .isInstanceOf(SQLException.class);
    }
}
