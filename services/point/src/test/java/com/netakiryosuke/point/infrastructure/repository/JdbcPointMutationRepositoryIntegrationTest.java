package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcPointMutationRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");

    @Test
    @DisplayName("初回付与・延長・期限世代の閉鎖と新世代を履歴から復元する")
    void persistsAndRehydratesEarnAndExpiry() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount initial = PointAccount.empty(memberId);
        PointMutationRecord first = record(initial.earn(100, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, first);
        PointAccount current = fixture.accountRepository.findById(memberId).orElseThrow();
        Instant later = NOW.plusSeconds(86400);
        PointMutationRecord second = record(current.earn(50, later), PointOperationKind.ORDER_SHIPPED, later);
        commit(fixture, second);
        PointAccount extended = fixture.accountRepository.findById(memberId).orElseThrow();
        Instant expired = NOW.plusSeconds(367L * 86400);
        PointMutationRecord third = record(extended.earn(30, expired), PointOperationKind.ORDER_SHIPPED, expired);

        // When
        commit(fixture, third);
        PointAccount restored = fixture.accountRepository.findById(memberId).orElseThrow();

        // Then
        Assertions.assertThat(restored).isEqualTo(third.mutation().account());
        Assertions.assertThat(restored.validityPeriods().getFirst().openedAt()).isEqualTo(NOW);
        Assertions.assertThat(restored.balance()).isEqualTo(30);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(4);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(3);
    }

    @Test
    @DisplayName("付与取消による負残高と後続付与の相殺を永続化する")
    void persistsDebtAndOffset() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(50, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        PointMutationRecord revoked = record(earned.mutation().account().revoke(70, NOW), PointOperationKind.RETURN_REFUNDED, NOW);
        commit(fixture, revoked);

        // When
        PointAccount indebted = fixture.accountRepository.findById(memberId).orElseThrow();
        PointMutationRecord offset = record(indebted.earn(15, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, offset);
        PointAccount restored = fixture.accountRepository.findById(memberId).orElseThrow();

        // Then
        Assertions.assertThat(indebted.balance()).isEqualTo(-20);
        Assertions.assertThat(restored.balance()).isEqualTo(-5);
        Assertions.assertThat(restored.realizedDebt()).isEqualTo(5);
        Assertions.assertThat(restored.availablePrincipal()).isZero();
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(3);
    }

    @Test
    @DisplayName("業務TXの失敗で口座・期限・操作・履歴を同時にロールバックする")
    void rollsBackEntireMutation() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(100, NOW), PointOperationKind.ORDER_SHIPPED, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.mutationRepository.save(record);
            throw new IllegalStateException("Synthetic rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("Synthetic rollback");
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
        Assertions.assertThat(historyCount(fixture, memberId)).isZero();
        Assertions.assertThat(operationCount(fixture, memberId)).isZero();
        Long periods = fixture.jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM point.point_validity_periods WHERE member_id = :memberId",
                Map.of("memberId", memberId), Long.class);
        Assertions.assertThat(periods).isZero();
    }

    @Test
    @DisplayName("古い集約版と重複操作キーを拒否して履歴を増やさない")
    void rejectsStaleSnapshotAndDuplicateKey() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount initial = PointAccount.empty(memberId);
        PointMutationRecord first = record(initial.earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, first);
        PointMutationRecord stale = record(initial.earn(20, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord next = record(first.mutation().account().earn(20, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord duplicate = new PointMutationRecord(next.mutation(), first.operationKey(), next.kind(),
                next.businessKey(), next.orderId(), next.orderSequence(), next.inputHash(), next.resultRef(),
                next.actorRef(), next.reason(), next.completedAt(), next.transactionIds());

        // When・Then
        Assertions.assertThatThrownBy(() -> commit(fixture, stale)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Point account snapshot conflict");
        Assertions.assertThatThrownBy(() -> commit(fixture, duplicate)).isInstanceOf(DataAccessException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(first.mutation().account());
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(1);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(1);
    }

    @Test
    @DisplayName("READ COMMITTEDの業務TX外では保存を拒否する")
    void rejectsWriteOutsideTransaction() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.mutationRepository.save(record))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
    }

    @Test
    @DisplayName("履歴と矛盾する保存口座は正常なDomainとして復元しない")
    void rejectsInconsistentStoredTotals() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, record);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            int changed = fixture.jdbcTemplate.update("""
                    UPDATE point.point_accounts SET balance = 11, available_principal = 11
                    WHERE member_id = :memberId
                    """, Map.of("memberId", memberId));
            Assertions.assertThat(changed).isEqualTo(1);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Stored point totals differ from ledger");
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(record.mutation().account());
    }

    private static void commit(PointPersistenceFixture fixture, PointMutationRecord record) {
        fixture.transactionTemplate.executeWithoutResult(status -> fixture.mutationRepository.save(record));
    }

    private static PointMutationRecord record(PointMutation mutation, PointOperationKind kind, Instant completedAt) {
        List<UUID> ids = mutation.ledger().stream().map(entry -> new UUID(0x0195f8ab12347000L,
                UUID.randomUUID().getLeastSignificantBits())).toList();
        return new PointMutationRecord(mutation, "fixture-" + UUID.randomUUID(), kind, "fixture-" + UUID.randomUUID(),
                UUID.randomUUID(), 2, "a".repeat(64), mutation.account().memberId().toString(),
                "fixture", "fixture", completedAt, ids);
    }

    private static Long historyCount(PointPersistenceFixture fixture, UUID memberId) {
        return fixture.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM point.point_transactions WHERE member_id = :memberId",
                Map.of("memberId", memberId), Long.class);
    }

    private static Long operationCount(PointPersistenceFixture fixture, UUID memberId) {
        return fixture.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM point.point_operations WHERE member_id = :memberId",
                Map.of("memberId", memberId), Long.class);
    }
}
