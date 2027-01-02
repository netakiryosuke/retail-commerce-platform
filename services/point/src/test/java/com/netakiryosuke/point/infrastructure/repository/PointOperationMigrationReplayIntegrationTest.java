package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "POINT_V5_MIGRATION_REPLAY", matches = "true")
class PointOperationMigrationReplayIntegrationTest {
    @Test
    @DisplayName("V4からV5へ移行した全口座を実Repositoryでロック・履歴再生し保存状態と照合する")
    void restoresMigratedAccounts() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        List<UUID> members = fixture.jdbcClient.sql("""
                SELECT member_id FROM point.point_accounts ORDER BY member_id
                """).query(UUID.class).list();

        // When
        List<PointAccount> restored = fixture.transactionTemplate.execute(status -> members.stream()
                .map(memberId -> fixture.accountRepository.findByIdForUpdate(memberId).orElseThrow())
                .toList());

        // Then
        Assertions.assertThat(members).containsExactly(
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                UUID.fromString("00000000-0000-0000-0000-000000000020"),
                UUID.fromString("00000000-0000-0000-0000-000000000021"),
                UUID.fromString("00000000-0000-0000-0000-000000000040"),
                UUID.fromString("00000000-0000-0000-0000-000000000050"),
                UUID.fromString("00000000-0000-0000-0000-000000000051"));
        Assertions.assertThat(restored).extracting(PointAccount::version).containsExactly(3L, 1L, 5L, 4L, 4L, 8L);
        Assertions.assertThat(restored).allSatisfy(account ->
                Assertions.assertThat(account.hasSameSnapshotAs(
                        fixture.accountRepository.findById(account.memberId()).orElseThrow())).isTrue());
        Assertions.assertThat(fixture.accountRepository.findById(
                UUID.fromString("00000000-0000-0000-0000-000000000003"))).isEmpty();
    }
}
