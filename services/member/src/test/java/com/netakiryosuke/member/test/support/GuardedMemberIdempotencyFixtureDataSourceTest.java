package com.netakiryosuke.member.test.support;

import java.sql.SQLException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GuardedMemberIdempotencyFixtureDataSourceTest {
    @Test
    @DisplayName("共有DB・外部アドレス・ループバック・不明な目印を接続前に拒否する")
    void rejectsUntrustedFixtureSettings() {
        // Given
        String validUrl = "jdbc:postgresql://172.18.0.2:5432/member";
        String marker = "a".repeat(64);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                GuardedMemberIdempotencyFixtureDataSource.create("jdbc:postgresql://127.0.0.1:5432/member", "member", "b".repeat(48), marker));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                GuardedMemberIdempotencyFixtureDataSource.create("jdbc:postgresql://example.invalid:5432/member", "member", "b".repeat(48), marker));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                GuardedMemberIdempotencyFixtureDataSource.create("jdbc:postgresql://172.18.0.2:5432/other", "member", "b".repeat(48), marker));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                GuardedMemberIdempotencyFixtureDataSource.create(validUrl, "postgres", "b".repeat(48), marker));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                GuardedMemberIdempotencyFixtureDataSource.create(validUrl, "member", "b".repeat(48), "unverified"));
    }

    @Test
    @DisplayName("明示的な別資格情報で接続ガードを迂回できない")
    void deniesCredentialOverride() {
        // Given
        GuardedMemberIdempotencyFixtureDataSource guarded = GuardedMemberIdempotencyFixtureDataSource.create(
                "jdbc:postgresql://172.18.0.2:5432/member", "member", "b".repeat(48), "a".repeat(64));

        // When
        // Then
        Assertions.assertThatThrownBy(() -> guarded.getConnection("postgres", "fixture")).isInstanceOf(SQLException.class);
    }
}
