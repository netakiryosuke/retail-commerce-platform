package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointReleaseMode;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.UnexpectedRollbackException;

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
        Long periods = fixture.jdbcClient.sql(
                "SELECT COUNT(*) FROM point.point_validity_periods WHERE member_id = :memberId").param("memberId", memberId).query(Long.class).single();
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
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
    }

    @Test
    @DisplayName("履歴と矛盾する保存口座は更新ロック時に拒否する")
    void rejectsInconsistentStoredTotals() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, record);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            int changed = fixture.jdbcClient.sql("""
                    UPDATE point.point_accounts SET balance = 11, available_principal = 11
                    WHERE member_id = :memberId
                    """).param("memberId", memberId).update();
            Assertions.assertThat(changed).isEqualTo(1);
            Assertions.assertThat(fixture.accountRepository.findById(memberId).orElseThrow().balance()).isEqualTo(11);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(record.mutation().account());
    }

    @Test
    @DisplayName("現在保存値の不変条件または初回付与根拠が失われた場合は通常照会でも拒否する")
    void rejectsInvalidCurrentSnapshot() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, record);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_accounts SET balance = 11
                    WHERE member_id = :memberId
                    """)
                    .param("memberId", memberId)
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    DELETE FROM point.point_transactions
                    WHERE member_id = :memberId
                    """)
                    .param("memberId", memberId)
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET kind = 'ReturnRefunded'
                    WHERE operation_key = :operationKey
                    """)
                    .param("operationKey", record.operationKey())
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(record.mutation().account());
    }

    @Test
    @DisplayName("初回付与根拠が現在版より未来または処理完了時刻より後であれば通常照会を拒否する")
    void rejectsCausallyInvalidFirstEarn() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, record);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_accounts SET version = 0
                    WHERE member_id = :memberId
                    """)
                    .param("memberId", memberId)
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET completed_at = :completedAt, operation_occurred_at = :completedAt
                    WHERE operation_key = :operationKey
                    """)
                    .param("completedAt", NOW.minusSeconds(1).atOffset(ZoneOffset.UTC))
                    .param("operationKey", record.operationKey())
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(record.mutation().account());
    }

    @Test
    @DisplayName("残高合計が一致していても操作内の履歴通番が破損していれば復元しない")
    void rejectsMalformedOperationHistory() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, record);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            int changed = fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions SET sequence = 2 WHERE id = :transactionId
                    """).param("transactionId", record.transactionIds().getFirst()).update();
            Assertions.assertThat(changed).isEqualTo(1);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(record.mutation().account());
    }

    @Test
    @DisplayName("別DataSourceのトランザクションを更新・口座ロックに流用できない")
    void rejectsWrongDataSourceTransaction() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        PointPersistenceFixture other = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord record = record(PointAccount.empty(memberId).earn(10, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);

        // When・Then
        other.transactionTemplate.executeWithoutResult(status -> {
            Assertions.assertThatThrownBy(() -> fixture.mutationRepository.save(record))
                    .isInstanceOf(IllegalTransactionStateException.class);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalTransactionStateException.class);
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
        Assertions.assertThat(operationCount(fixture, memberId)).isZero();
    }

    @Test
    @DisplayName("途中の永続化例外を呼出側で捕捉しても先行操作・期限変更をコミットしない")
    void rollsBackWhenCallerCatchesMutationFailure() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord first = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, first);
        Instant later = NOW.plusSeconds(86400);
        PointMutationRecord next = record(first.mutation().account().earn(20, later), PointOperationKind.ORDER_SHIPPED, later);
        PointMutationRecord duplicateHistory = new PointMutationRecord(next.mutation(), next.operationKey(), next.kind(),
                next.businessKey(), next.orderId(), next.orderSequence(), next.inputHash(), next.resultRef(),
                next.actorRef(), next.reason(), next.completedAt(), first.transactionIds());

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            Assertions.assertThatThrownBy(() -> fixture.mutationRepository.save(duplicateHistory))
                    .isInstanceOf(DataAccessException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(first.mutation().account());
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(1);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(1);
    }

    @Test
    @DisplayName("SQL障害でない途中検証例外を捕捉しても参加トランザクションはrollback-onlyになる")
    void rollsBackWhenCallerCatchesValidationFailure() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount initial = PointAccount.empty(memberId);
        PointMutationRecord first = record(initial.earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord stale = record(initial.earn(20, NOW), PointOperationKind.ORDER_SHIPPED, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.mutationRepository.save(first);
            Assertions.assertThatThrownBy(() -> fixture.mutationRepository.save(stale))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Point account snapshot conflict");
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
        Assertions.assertThat(historyCount(fixture, memberId)).isZero();
        Assertions.assertThat(operationCount(fixture, memberId)).isZero();
    }

    @Test
    @DisplayName("異なるDBマーカーの接続は安全な固定メッセージで拒否する")
    void rejectsWrongFixtureMarker() {
        // Given
        String actual = System.getenv("POINT_JDBC_TEST_MARKER");
        String other = (actual.startsWith("0") ? "1" : "0") + actual.substring(1);

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointPersistenceFixture(other))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(SQLException.class)
                .hasRootCauseMessage("Isolated Point fixture could not be verified");
    }

    @Test
    @DisplayName("口座なし0pt初回成立を記録し、後続付与後も口座なし記録に履歴を結び付けない")
    void preservesAccountlessOperationAfterFirstEarn() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String acceptedKey = "accepted-" + UUID.randomUUID();
        String businessKey = "accepted-" + UUID.randomUUID();
        Map<String, Object> accepted = Map.of("operationKey", acceptedKey, "memberId", memberId,
                "businessKey", businessKey, "orderId", orderId, "inputHash", "a".repeat(64),
                "resultRef", orderId.toString(), "completedAt", NOW.atOffset(ZoneOffset.UTC));
        String insertAccepted = """
                INSERT INTO point.point_operations
                    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
                     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at)
                VALUES (:operationKey, :memberId, NULL, NULL, NULL, 'OrderAccepted', :businessKey,
                        :orderId, 1, :inputHash, :resultRef, :completedAt)
                """;
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> fixture.jdbcClient.sql(insertAccepted).params(accepted).update());
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
        Assertions.assertThat(historyCount(fixture, memberId)).isZero();
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(1);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.jdbcClient.sql(insertAccepted).params(accepted).update())).isInstanceOf(DataAccessException.class);
        PointMutationRecord prepared = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord earned = new PointMutationRecord(prepared.mutation(), prepared.operationKey(), prepared.kind(),
                prepared.businessKey(), orderId, 2L, prepared.inputHash(), prepared.resultRef(), prepared.actorRef(),
                prepared.reason(), prepared.completedAt(), prepared.transactionIds());
        commit(fixture, earned);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(earned.mutation().account());
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM point.point_operations
                WHERE operation_key = :operationKey AND account_member_id IS NULL
                    AND account_version_before IS NULL AND account_version_after IS NULL
                """).param("operationKey", acceptedKey).query(Long.class).single()).isEqualTo(1);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.jdbcClient.sql("""
                        INSERT INTO point.point_transactions
                            (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta,
                             available_principal_delta, realized_debt_delta, resulting_balance, resulting_reserved,
                             epoch, occurred_at, actor_ref, reason)
                        SELECT :id, member_id, :acceptedKey, sequence, kind, balance_delta, reserved_delta,
                               available_principal_delta, realized_debt_delta, resulting_balance, resulting_reserved,
                               epoch, occurred_at, actor_ref, reason
                        FROM point.point_transactions WHERE operation_key = :earnedKey
                        """).params(Map.of("id", UUID.randomUUID(), "acceptedKey", acceptedKey,
                                "earnedKey", earned.operationKey())).update())).isInstanceOf(DataAccessException.class);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(1);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(2);
    }

    @Test
    @DisplayName("同一時刻の履歴をID順でなく口座版の因果順で復元し、版欠損や重複を拒否する")
    void rehydratesSameTimeByCausalVersion() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord firstPrepared = record(PointAccount.empty(memberId).earn(10, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        long historySuffix = UUID.randomUUID().getLeastSignificantBits() & 0x0fff_ffff_ffff_ffffL;
        PointMutationRecord first = withHistoryId(firstPrepared, new UUID(0x0195f8ab12347000L, 0x9000000000000000L | historySuffix));
        PointMutationRecord secondPrepared = record(first.mutation().account().earn(20, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord second = withHistoryId(secondPrepared, new UUID(0x0195f8ab12347000L, 0x8000000000000000L | historySuffix));
        commit(fixture, first);
        commit(fixture, second);

        // When・Then
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(second.mutation().account());
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT account_version_after FROM point.point_operations
                WHERE account_member_id = :memberId ORDER BY account_version_after
                """).param("memberId", memberId).query(Long.class).list()).containsExactly(1L, 2L);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.jdbcClient.sql("""
                        UPDATE point.point_operations SET account_version_after = 1, account_version_before = 0
                        WHERE operation_key = :operationKey
                        """).params(Map.of("operationKey", second.operationKey())).update())).isInstanceOf(DataAccessException.class);
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET account_version_before = 0
                    WHERE operation_key = :operationKey
                    """).params(Map.of("operationKey", second.operationKey())).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(second.mutation().account());
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions SET occurred_at = :earlier
                    WHERE operation_key = :operationKey
                    """).param("earlier", NOW.minusSeconds(1).atOffset(ZoneOffset.UTC))
                    .param("operationKey", second.operationKey()).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("失効後の原資残存と次世代付与後の旧世代失効を拒否する")
    void rejectsExpiryThatLeavesPrincipalOrFollowsNextEpochEarn() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        Instant expired = NOW.plusSeconds(367L * 86400);
        PointMutationRecord first = record(PointAccount.empty(memberId).earn(10, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord second = record(first.mutation().account().earn(20, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord third = record(second.mutation().account().earn(5, expired),
                PointOperationKind.ORDER_SHIPPED, expired);
        commit(fixture, first);
        commit(fixture, second);
        commit(fixture, third);

        // When・Then
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(third.mutation().account());
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions
                    SET balance_delta = -29, available_principal_delta = -29, resulting_balance = 1
                    WHERE operation_key = :operationKey AND kind = 'EXPIRE'
                    """).param("operationKey", third.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions SET resulting_balance = 6
                    WHERE operation_key = :operationKey AND kind = 'EARN'
                    """).param("operationKey", third.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_accounts SET balance = 6, available_principal = 6
                    WHERE member_id = :memberId
                    """).param("memberId", memberId).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET completed_at = :expired, operation_occurred_at = :expired
                    WHERE operation_key = :operationKey
                    """).param("expired", expired.atOffset(ZoneOffset.UTC))
                    .param("operationKey", second.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions SET epoch = 2, occurred_at = :expired
                    WHERE operation_key = :operationKey
                    """).param("expired", expired.atOffset(ZoneOffset.UTC))
                    .param("operationKey", second.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions
                    SET balance_delta = -10, available_principal_delta = -10, resulting_balance = 20
                    WHERE operation_key = :operationKey AND kind = 'EXPIRE'
                    """).param("operationKey", third.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions SET resulting_balance = 25
                    WHERE operation_key = :operationKey AND kind = 'EARN'
                    """).param("operationKey", third.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_accounts SET balance = 25, available_principal = 25
                    WHERE member_id = :memberId
                    """).param("memberId", memberId).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions
                    SET balance_delta = -30, available_principal_delta = -30, resulting_balance = 0
                    WHERE operation_key = :operationKey AND kind = 'EXPIRE'
                    """).param("operationKey", third.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_transactions SET resulting_balance = 5
                    WHERE operation_key = :operationKey AND kind = 'EARN'
                    """).param("operationKey", third.operationKey()).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_accounts SET balance = 5, available_principal = 5
                    WHERE member_id = :memberId
                    """).param("memberId", memberId).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(third.mutation().account());
    }

    @Test
    @DisplayName("異なる会員口座や版片側だけの操作参照をDBが拒否する")
    void rejectsInvalidAccountAssociation() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        UUID otherMemberId = UUID.randomUUID();
        PointMutationRecord first = record(PointAccount.empty(memberId).earn(10, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord other = record(PointAccount.empty(otherMemberId).earn(20, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, first);
        commit(fixture, other);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.jdbcClient.sql("""
                        UPDATE point.point_operations SET account_member_id = :other
                        WHERE operation_key = :operationKey
                        """).params(Map.of("other", otherMemberId, "operationKey", first.operationKey())).update())).isInstanceOf(DataAccessException.class);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.jdbcClient.sql("""
                        UPDATE point.point_operations SET account_version_before = NULL
                        WHERE operation_key = :operationKey
                        """).params(Map.of("operationKey", first.operationKey())).update())).isInstanceOf(DataAccessException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(first.mutation().account());
    }

    @Test
    @DisplayName("同時刻の複数予約と取消に伴う原資減額を単一TXで保存し復元する")
    void persistsHeldReservationsAndRevokedPrincipal() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        PointAccount before = earned.mutation().account();
        long suffix = UUID.randomUUID().getLeastSignificantBits() & 0x0fff_ffff_ffff_ffffL;
        UUID firstId = new UUID(0x0195f8ab12347000L, 0x9000000000000000L | suffix);
        UUID secondId = new UUID(0x0195f8ab12347000L, 0x8000000000000000L | suffix);
        PointMutationRecord first = reservationRecord(before.reserve(firstId, "reserve-" + firstId,
                UUID.randomUUID(), UUID.randomUUID(), 40, true, NOW));
        PointMutationRecord second = reservationRecord(first.mutation().account().reserve(secondId,
                "reserve-" + secondId, UUID.randomUUID(), UUID.randomUUID(), 40, true, NOW));

        // When
        commit(fixture, first);
        commit(fixture, second);
        PointAccount directlyRestored = fixture.accountRepository.findById(memberId).orElseThrow();
        PointMutationRecord revoked = record(directlyRestored.revoke(50, NOW),
                PointOperationKind.RETURN_REFUNDED, NOW);
        commit(fixture, revoked);

        // Then
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(revoked.mutation().account());
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount restored = fixture.accountRepository.findByIdForUpdate(memberId).orElseThrow();
            Assertions.assertThat(restored.reservations())
                    .containsExactlyInAnyOrderElementsOf(revoked.mutation().account().reservations());
            Assertions.assertThat(restored.reserved()).isEqualTo(80);
            Assertions.assertThat(restored.balance()).isEqualTo(50);
        });
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM point.point_operations
                WHERE account_member_id = :memberId AND kind = 'reserve'
                    AND order_id IS NULL AND order_sequence IS NULL
                """).param("memberId", memberId).query(Long.class).single()).isEqualTo(2);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM point.point_reservation_principal_changes
                JOIN point.point_transactions ON point_transactions.id = point_reservation_principal_changes.transaction_id
                WHERE point_transactions.member_id = :memberId
                """).param("memberId", memberId).query(Long.class).single()).isEqualTo(3);
    }

    @Test
    @DisplayName("別会員の予約キー重複を拒否し操作・台帳・口座をロールバックする")
    void rollsBackCollidingReservationKey() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID firstMember = UUID.randomUUID();
        UUID secondMember = UUID.randomUUID();
        PointMutationRecord firstEarn = record(PointAccount.empty(firstMember).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        PointMutationRecord secondEarn = record(PointAccount.empty(secondMember).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, firstEarn);
        commit(fixture, secondEarn);
        long suffix = UUID.randomUUID().getLeastSignificantBits() & 0x0fff_ffff_ffff_ffffL;
        UUID reservationId = new UUID(0x0195f8ab12347000L, 0x9000000000000000L | suffix);
        UUID collisionId = new UUID(0x0195f8ab12347000L, 0x8000000000000000L | suffix);
        String key = "reserve-" + reservationId;
        commit(fixture, reservationRecord(firstEarn.mutation().account().reserve(
                reservationId, key, UUID.randomUUID(), UUID.randomUUID(), 10, true, NOW)));
        PointMutationRecord collision = reservationRecord(secondEarn.mutation().account().reserve(
                collisionId, key, UUID.randomUUID(), UUID.randomUUID(), 10, true, NOW));

        // When・Then
        Assertions.assertThatThrownBy(() -> commit(fixture, collision)).isInstanceOf(DataAccessException.class);
        Assertions.assertThat(fixture.accountRepository.findById(secondMember)).contains(secondEarn.mutation().account());
        Assertions.assertThat(historyCount(fixture, secondMember)).isEqualTo(1);
        Assertions.assertThat(operationCount(fixture, secondMember)).isEqualTo(1);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM point.point_reservations WHERE member_id = :memberId
                """).param("memberId", secondMember).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("別TXで同じ版の予約が競合した場合は行ロック待ち後に一方だけ確定する")
    void rejectsConcurrentReservationWithStaleVersion() throws Exception {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        PointAccount before = earned.mutation().account();
        UUID firstId = newReservationId();
        UUID secondId = newReservationId();
        PointMutationRecord winner = reservationRecord(before.reserve(firstId, "reserve-" + firstId,
                UUID.randomUUID(), UUID.randomUUID(), 70, true, NOW));
        PointMutationRecord loser = reservationRecord(before.reserve(secondId, "reserve-" + secondId,
                UUID.randomUUID(), UUID.randomUUID(), 70, true, NOW));
        CountDownLatch permitCommit = new CountDownLatch(1);
        CompletableFuture<Integer> winnerPid = new CompletableFuture<>();
        CompletableFuture<Integer> loserPid = new CompletableFuture<>();

        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winningWrite = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
                fixture.mutationRepository.save(winner);
                winnerPid.complete(fixture.jdbcClient.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                awaitCommitPermission(permitCommit);
            }));
            try {
                int blocker = winnerPid.get(5, TimeUnit.SECONDS);
                Future<?> losingWrite = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
                    loserPid.complete(fixture.jdbcClient.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                    fixture.mutationRepository.save(loser);
                }));
                int blocked = loserPid.get(5, TimeUnit.SECONDS);
                Assertions.assertThat(blocked).isNotEqualTo(blocker);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                boolean observedLock = false;
                while (System.nanoTime() < deadline && !losingWrite.isDone()) {
                    observedLock = fixture.jdbcClient.sql("SELECT :blocker = ANY(pg_blocking_pids(:blocked))")
                            .param("blocker", blocker).param("blocked", blocked).query(Boolean.class).single();
                    if (observedLock) {
                        break;
                    }
                    Thread.sleep(20);
                }
                Assertions.assertThat(observedLock).isTrue();
                permitCommit.countDown();
                winningWrite.get(5, TimeUnit.SECONDS);

                Assertions.assertThatThrownBy(() -> losingWrite.get(5, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("Point account snapshot conflict");
            } finally {
                permitCommit.countDown();
            }
        }
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(winner.mutation().account());
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(winner.mutation().account()));
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT id FROM point.point_reservations
                WHERE member_id = :memberId
                """).param("memberId", memberId).query(UUID.class).list()).containsExactly(firstId);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT reservation_id FROM point.point_reservation_principal_changes
                JOIN point.point_transactions ON point_transactions.id = point_reservation_principal_changes.transaction_id
                WHERE point_transactions.member_id = :memberId
                """).param("memberId", memberId).query(UUID.class).list()).containsExactly(firstId);
    }

    @Test
    @DisplayName("保証額を保持したまま原資ゼロへの取消と旧世代失効・新世代付与を永続化する")
    void persistsExhaustedHeldPrincipalAcrossExpiry() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        Instant expired = NOW.plusSeconds(367L * 86400);
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        UUID reservationId = newReservationId();
        PointMutationRecord reserved = reservationRecord(earned.mutation().account().reserve(reservationId,
                "reserve-" + reservationId, UUID.randomUUID(), UUID.randomUUID(), 80, true, NOW));
        commit(fixture, reserved);
        PointMutationRecord revoked = record(reserved.mutation().account().revoke(100, NOW),
                PointOperationKind.RETURN_REFUNDED, NOW);
        commit(fixture, revoked);

        // When
        PointAccount exhausted = fixture.accountRepository.findById(memberId).orElseThrow();
        PointMutationRecord renewed = record(exhausted.earn(100, expired), PointOperationKind.ORDER_SHIPPED, expired);
        commit(fixture, renewed);

        // Then
        Assertions.assertThat(exhausted.reservations().getFirst().protectedPrincipal()).isZero();
        Assertions.assertThat(exhausted.balance()).isZero();
        Assertions.assertThat(exhausted.availableAt(expired, true)).isZero();
        PointAccount restored = fixture.accountRepository.findById(memberId).orElseThrow();
        Assertions.assertThat(restored).isEqualTo(renewed.mutation().account());
        Assertions.assertThat(restored.reservations().getFirst().protectedPrincipal()).isZero();
        Assertions.assertThat(restored.reserved()).isEqualTo(80);
        Assertions.assertThat(restored.currentEpoch()).isEqualTo(2L);
        Assertions.assertThat(restored.validityPeriods().getFirst().closedAt()).isEqualTo(expired);
        Assertions.assertThat(restored.availableAt(expired, true)).isEqualTo(20);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(restored));
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT resulting_principal FROM point.point_reservation_principal_changes
                JOIN point.point_transactions ON point_transactions.id = point_reservation_principal_changes.transaction_id
                WHERE reservation_id = :reservationId ORDER BY point_transactions.kind DESC
                """).param("reservationId", reservationId).query(Long.class).list()).containsExactlyInAnyOrder(80L, 0L);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(5);
    }

    private static void awaitCommitPermission(CountDownLatch permitCommit) {
        try {
            if (!permitCommit.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Reservation test commit permission timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Reservation test interrupted", exception);
        }
    }

    @Test
    @DisplayName("台帳なしの注文固定を操作起点で復元し既存履歴を増やさない")
    void persistsBindingWithoutLedger() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        PointMutationRecord binding = bindingRecord(held, UUID.randomUUID(), NOW.plusSeconds(1));

        // When
        commit(fixture, binding);

        // Then
        PointAccount bound = binding.mutation().account();
        Assertions.assertThat(bound.version()).isEqualTo(held.version() + 1);
        Assertions.assertThat(binding.transactionIds()).isEmpty();
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(bound);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(bound));
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(3);
        Assertions.assertThatThrownBy(() -> commit(fixture, binding)).isInstanceOf(IllegalStateException.class);

        PointMutationRecord revocation = record(bound.revoke(30, NOW.plusSeconds(2)), PointOperationKind.RETURN_REFUNDED,
                NOW.plusSeconds(2));
        commit(fixture, revocation);
        PointAccount revoked = revocation.mutation().account();
        Assertions.assertThat(revoked.reservations().getFirst().protectedPrincipal()).isEqualTo(70);
        Assertions.assertThat(revoked.reservations().getFirst().orderId()).isEqualTo(binding.orderId());
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(revoked));
    }

    @Test
    @DisplayName("期限切れと注文固定を同一TXに保存し途中失敗は両方ロールバックする")
    void persistsBindingAfterExpiryAtomically() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        PointMutationRecord binding = bindingRecord(held, UUID.randomUUID(), NOW.plusSeconds(367L * 86400));

        // When
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.mutationRepository.save(binding);
            status.setRollbackOnly();
        });

        // Then
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(held);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(2);
        commit(fixture, binding);
        PointAccount bound = binding.mutation().account();
        Assertions.assertThat(bound.version()).isEqualTo(held.version() + 2);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(bound);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(bound));
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(3);
    }

    @Test
    @DisplayName("操作根拠の注文IDまたは業務時刻を改変した履歴は更新ロックで拒否する")
    void rejectsTamperedBindingEvidence() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        PointMutationRecord binding = bindingRecord(held, UUID.randomUUID(), NOW.plusSeconds(1));
        commit(fixture, binding);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET order_id = :wrongOrderId
                    WHERE operation_key = :operationKey
                    """)
                    .param("wrongOrderId", UUID.randomUUID())
                    .param("operationKey", binding.operationKey())
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET operation_occurred_at = :beforeReservation
                    WHERE operation_key = :operationKey
                    """)
                    .param("beforeReservation", NOW.minusSeconds(1).atOffset(ZoneOffset.UTC))
                    .param("operationKey", binding.operationKey())
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("同額同時刻の別予約から操作対象IDだけを注文固定し、誤対象の改変を拒否する")
    void distinguishesBindingTargetAcrossEqualReservations() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        long randomSuffix = UUID.randomUUID().getLeastSignificantBits() & 0x0fff_ffff_ffff_ffffL;
        UUID firstId = new UUID(0x0195f8ab12347000L, 0x9000000000000000L | randomSuffix);
        UUID targetId = new UUID(0x0195f8ab12347000L, 0x8000000000000000L | randomSuffix);
        PointMutationRecord first = reservationRecord(earned.mutation().account().reserve(firstId,
                "reserve-" + firstId, UUID.randomUUID(), UUID.randomUUID(), 40, true, NOW));
        commit(fixture, first);
        PointMutationRecord second = reservationRecord(first.mutation().account().reserve(targetId,
                "reserve-" + targetId, UUID.randomUUID(), UUID.randomUUID(), 40, true, NOW));
        commit(fixture, second);
        PointAccount held = second.mutation().account();
        PointReservation target = held.reservations().getLast();
        PointMutationRecord binding = bindingRecord(held, target, UUID.randomUUID(), NOW.plusSeconds(1));

        // When
        commit(fixture, binding);

        // Then
        PointAccount bound = binding.mutation().account();
        PointAccount direct = fixture.accountRepository.findById(memberId).orElseThrow();
        Assertions.assertThat(direct.hasSameSnapshotAs(bound)).isTrue();
        Assertions.assertThat(direct.reservations()).filteredOn(reservation -> reservation.id().equals(targetId))
                .singleElement().satisfies(reservation -> {
                    Assertions.assertThat(reservation.orderId()).isEqualTo(binding.orderId());
                    Assertions.assertThat(reservation.version()).isEqualTo(1L);
                });
        Assertions.assertThat(direct.reservations()).filteredOn(reservation -> reservation.id().equals(firstId))
                .singleElement().satisfies(reservation -> {
                    Assertions.assertThat(reservation.orderId()).isNull();
                    Assertions.assertThat(reservation.version()).isZero();
                });
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount replayed = fixture.accountRepository.findByIdForUpdate(memberId).orElseThrow();
            Assertions.assertThat(replayed.hasSameSnapshotAs(bound)).isTrue();
            Assertions.assertThat(replayed.hasSameSnapshotAs(direct)).isTrue();
        });
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(4);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(3);
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET target_reservation_id = :wrongTarget
                    WHERE operation_key = :operationKey
                    """)
                    .param("wrongTarget", firstId)
                    .param("operationKey", binding.operationKey())
                    .update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("同一予約の別注文への並行固定は口座ロック待ち後に一方だけ確定する")
    void rejectsConcurrentBindingToDifferentOrders() throws Exception {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        PointMutationRecord winner = bindingRecord(held, UUID.randomUUID(), NOW.plusSeconds(1));
        PointMutationRecord loser = bindingRecord(held, UUID.randomUUID(), NOW.plusSeconds(1));
        CountDownLatch permitCommit = new CountDownLatch(1);
        CompletableFuture<Integer> winnerPid = new CompletableFuture<>();
        CompletableFuture<Integer> loserPid = new CompletableFuture<>();

        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winningWrite = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
                fixture.mutationRepository.save(winner);
                winnerPid.complete(fixture.jdbcClient.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                awaitCommitPermission(permitCommit);
            }));
            try {
                int blocker = winnerPid.get(5, TimeUnit.SECONDS);
                Future<?> losingWrite = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
                    loserPid.complete(fixture.jdbcClient.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                    fixture.mutationRepository.save(loser);
                }));
                int blocked = loserPid.get(5, TimeUnit.SECONDS);
                Assertions.assertThat(blocked).isNotEqualTo(blocker);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                boolean observedLock = false;
                while (System.nanoTime() < deadline && !losingWrite.isDone()) {
                    observedLock = fixture.jdbcClient.sql("SELECT :blocker = ANY(pg_blocking_pids(:blocked))")
                            .param("blocker", blocker).param("blocked", blocked).query(Boolean.class).single();
                    if (observedLock) {
                        break;
                    }
                    Thread.sleep(20);
                }
                Assertions.assertThat(observedLock).isTrue();
                permitCommit.countDown();
                winningWrite.get(5, TimeUnit.SECONDS);
                Assertions.assertThatThrownBy(() -> losingWrite.get(5, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("Point account snapshot conflict");
            } finally {
                permitCommit.countDown();
            }
        }
        PointAccount bound = winner.mutation().account();
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(bound);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(bound));
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(3);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT order_id FROM point.point_operations
                WHERE member_id = :memberId AND kind = 'OrderAccepted'
                """).param("memberId", memberId).query(UUID.class).list()).containsExactly(winner.orderId());
    }

    @Test
    @DisplayName("同期補償解除と期限失効を同一TXで確定しその後の更新でも復元する")
    void persistsExpiredCompensationReleaseAtomically() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        UUID reservationId = held.reservations().getFirst().id();
        Instant occurredAt = NOW.plusSeconds(367L * 86400);
        PointMutation release = held.releaseCompensation(reservationId, occurredAt);
        PointMutationRecord record = releaseRecord(release, reservationId, PointReleaseMode.CHECKOUT_COMPENSATION, null, occurredAt);

        // When
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.mutationRepository.save(record);
            status.setRollbackOnly();
        });

        // Then
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(held);
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(2);
        commit(fixture, record);
        PointAccount released = release.account();
        Assertions.assertThat(released.balance()).isZero();
        Assertions.assertThat(released.reserved()).isZero();
        Assertions.assertThat(released.reservations().getFirst().state()).isEqualTo(PointReservationState.RELEASED);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(5);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(released);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(released));
        Assertions.assertThatThrownBy(() -> commit(fixture, record)).isInstanceOf(IllegalStateException.class);
        PointMutationRecord renewed = record(released.earn(20, occurredAt.plusSeconds(1)),
                PointOperationKind.ORDER_SHIPPED, occurredAt.plusSeconds(1));
        commit(fixture, renewed);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(renewed.mutation().account());
    }

    @Test
    @DisplayName("注文固定済み予約を取消イベントで解除し注文IDと台帳を保持する")
    void persistsOrderCancellationRelease() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        UUID reservationId = held.reservations().getFirst().id();
        UUID orderId = UUID.randomUUID();
        PointMutationRecord binding = bindingRecord(held, orderId, NOW.plusSeconds(1));
        commit(fixture, binding);
        PointAccount bound = binding.mutation().account();
        Instant occurredAt = NOW.plusSeconds(2);
        PointMutation release = bound.releaseOrder(reservationId, orderId, occurredAt);
        PointMutationRecord cancelled = new PointMutationRecord(release, "fixture-" + UUID.randomUUID(),
                PointOperationKind.ORDER_CANCELLED, "fixture-" + UUID.randomUUID(), orderId, 2L,
                "a".repeat(64), reservationId.toString(), "fixture", "fixture", occurredAt,
                release.ledger().stream().map(entry -> newReservationId()).toList(), occurredAt, reservationId);

        // When
        commit(fixture, cancelled);

        // Then
        PointAccount released = release.account();
        Assertions.assertThat(released.balance()).isEqualTo(100);
        Assertions.assertThat(released.reserved()).isZero();
        Assertions.assertThat(released.reservations().getFirst().orderId()).isEqualTo(orderId);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(released);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(released));
    }

    @Test
    @DisplayName("未固定予約を取消理由で解除した後に根拠を改変すると更新ロックで拒否する")
    void rejectsTamperedReleaseTarget() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointAccount held = seedBindingAccount(fixture, memberId);
        UUID reservationId = held.reservations().getFirst().id();
        UUID orderId = UUID.randomUUID();
        PointMutation release = held.releaseOrder(reservationId, orderId, NOW);
        PointMutationRecord record = releaseRecord(release, reservationId, PointReleaseMode.ORDER_CANCELLED, orderId, NOW);
        commit(fixture, record);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET target_order_id = :otherOrderId WHERE operation_key = :key
                    """).param("otherOrderId", UUID.randomUUID()).param("key", record.operationKey()).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(release.account());
    }

    @Test
    @DisplayName("同額・同世代で原資ゼロの複数予約でも対象IDだけを解除し改竄を更新ロックで拒否する")
    void rejectsWrongZeroPrincipalReleaseTarget() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        UUID targetId = newReservationId();
        UUID otherId = newReservationId();
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        PointMutationRecord target = reservationRecord(earned.mutation().account().reserve(targetId,
                "fixture-" + targetId, UUID.randomUUID(), UUID.randomUUID(), 40, true, NOW));
        commit(fixture, target);
        PointMutationRecord other = reservationRecord(target.mutation().account().reserve(otherId,
                "fixture-" + otherId, UUID.randomUUID(), UUID.randomUUID(), 40, true, NOW));
        commit(fixture, other);
        PointMutationRecord revoked = record(other.mutation().account().revoke(100, NOW),
                PointOperationKind.RETURN_REFUNDED, NOW);
        commit(fixture, revoked);
        PointAccount exhausted = revoked.mutation().account();
        Assertions.assertThat(exhausted.reservations()).allSatisfy(reservation -> {
            Assertions.assertThat(reservation.protectedPrincipal()).isZero();
            Assertions.assertThat(reservation.amount()).isEqualTo(40);
            Assertions.assertThat(reservation.epoch()).isEqualTo(1);
        });
        PointMutation release = exhausted.releaseCompensation(targetId, NOW);
        PointMutationRecord operation = releaseRecord(release, targetId, PointReleaseMode.CHECKOUT_COMPENSATION, null, NOW);

        // When
        commit(fixture, operation);

        // Then
        Assertions.assertThat(release.ledger()).hasSize(1);
        Assertions.assertThat(release.ledger().getFirst().principalChanges()).isEmpty();
        PointAccount restored = fixture.accountRepository.findById(memberId).orElseThrow();
        Assertions.assertThat(restored.reserved()).isEqualTo(40);
        Assertions.assertThat(restored.reservations()).filteredOn(reservation -> reservation.id().equals(targetId))
                .singleElement().extracting(PointReservation::state).isEqualTo(PointReservationState.RELEASED);
        Assertions.assertThat(restored.reservations()).filteredOn(reservation -> reservation.id().equals(otherId))
                .singleElement().extracting(PointReservation::state).isEqualTo(PointReservationState.HELD);
        fixture.transactionTemplate.executeWithoutResult(status -> {
            Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId).orElseThrow()
                    .hasSameSnapshotAs(restored)).isTrue();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_operations SET target_reservation_id = :otherId WHERE operation_key = :key
                    """).param("otherId", otherId).param("key", operation.operationKey()).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(restored);
    }

    @Test
    @DisplayName("終端更新後に履歴挿入が失敗し呼出側が捕捉しても全変更をロールバックする")
    void rollsBackReleaseWhenCallerCatchesLedgerInsertFailure() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW),
                PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        UUID reservationId = newReservationId();
        PointMutationRecord reserved = reservationRecord(earned.mutation().account().reserve(reservationId,
                "fixture-" + reservationId, UUID.randomUUID(), UUID.randomUUID(), 80, true, NOW));
        commit(fixture, reserved);
        PointAccount held = reserved.mutation().account();
        PointMutation release = held.releaseCompensation(reservationId, NOW);
        PointMutationRecord operation = releaseRecord(release, reservationId, PointReleaseMode.CHECKOUT_COMPENSATION, null, NOW);
        PointMutationRecord duplicateHistory = new PointMutationRecord(release, operation.operationKey(), operation.kind(),
                operation.businessKey(), operation.orderId(), operation.orderSequence(), operation.inputHash(),
                operation.resultRef(), operation.actorRef(), operation.reason(), operation.completedAt(),
                earned.transactionIds(), operation.operationOccurredAt(), reservationId, operation.releaseMode(), null);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            Assertions.assertThatThrownBy(() -> fixture.mutationRepository.save(duplicateHistory))
                    .isInstanceOf(DataAccessException.class).hasRootCauseInstanceOf(SQLException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(held);
        fixture.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(held));
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(2);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM point.point_reservation_principal_changes WHERE reservation_id = :reservationId
                """).param("reservationId", reservationId).query(Long.class).single()).isEqualTo(1);
        commit(fixture, operation);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(release.account());
    }

    private static PointMutationRecord releaseRecord(PointMutation mutation, UUID reservationId,
            PointReleaseMode mode, UUID orderId, Instant occurredAt) {
        return new PointMutationRecord(mutation, "fixture-" + UUID.randomUUID(), PointOperationKind.RELEASE,
                null, null, null, "a".repeat(64), reservationId.toString(), "fixture", "fixture", occurredAt,
                mutation.ledger().stream().map(entry -> newReservationId()).toList(), occurredAt, reservationId, mode, orderId);
    }

    private static PointAccount seedBindingAccount(PointPersistenceFixture fixture, UUID memberId) {
        PointMutationRecord earned = record(PointAccount.empty(memberId).earn(100, NOW), PointOperationKind.ORDER_SHIPPED, NOW);
        commit(fixture, earned);
        PointMutationRecord reserved = reservationRecord(earned.mutation().account().reserve(
                newReservationId(), "fixture-" + UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 80, true, NOW));
        commit(fixture, reserved);
        return reserved.mutation().account();
    }

    private static PointMutationRecord bindingRecord(PointAccount held, UUID orderId, Instant occurredAt) {
        return bindingRecord(held, held.reservations().getFirst(), orderId, occurredAt);
    }

    private static PointMutationRecord bindingRecord(PointAccount held, PointReservation reservation, UUID orderId,
            Instant occurredAt) {
        PointMutation mutation = held.bindOrder(reservation.id(), orderId, held.memberId(), reservation.checkoutId(),
                reservation.amount(), occurredAt);
        List<UUID> transactionIds = mutation.ledger().stream().map(entry -> newReservationId()).toList();
        return new PointMutationRecord(mutation, "fixture-" + UUID.randomUUID(), PointOperationKind.ORDER_ACCEPTED,
                "fixture-" + UUID.randomUUID(), orderId, 1L, "a".repeat(64), reservation.id().toString(),
                "fixture", "fixture", occurredAt.plusSeconds(1), transactionIds, occurredAt, reservation.id());
    }

    private static UUID newReservationId() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }

    private static PointMutationRecord reservationRecord(PointMutation mutation) {
        List<UUID> ids = mutation.ledger().stream().map(entry -> new UUID(0x0195f8ab12347000L,
                UUID.randomUUID().getLeastSignificantBits())).toList();
        return new PointMutationRecord(mutation, "fixture-" + UUID.randomUUID(), PointOperationKind.RESERVE,
                null, null, null, "a".repeat(64), mutation.account().reservations().getLast().id().toString(),
                "fixture", "fixture", NOW, ids);
    }

    private static PointMutationRecord withHistoryId(PointMutationRecord source, UUID transactionId) {
        return new PointMutationRecord(source.mutation(), source.operationKey(), source.kind(), source.businessKey(),
                source.orderId(), source.orderSequence(), source.inputHash(), source.resultRef(), source.actorRef(),
                source.reason(), source.completedAt(), List.of(transactionId));
    }

    private static void commit(PointPersistenceFixture fixture, PointMutationRecord record) {
        fixture.transactionTemplate.executeWithoutResult(status -> fixture.mutationRepository.save(record));
    }

    @Test
    @DisplayName("手動付与の初回・期限延長・訂正・新世代を原操作と監査履歴から復元する")
    void persistsAdjustmentProvenance() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord first = adjustment(PointAccount.empty(memberId).adjust(100, AdjustmentKind.NEW_EARN, NOW));
        commit(fixture, first);
        Instant dayTwo = NOW.plusSeconds(86400);
        PointMutationRecord extend = adjustment(first.mutation().account().adjust(30, AdjustmentKind.NEW_EARN, dayTwo));
        commit(fixture, extend);
        PointMutationRecord correction = adjustment(extend.mutation().account().adjust(-150, AdjustmentKind.CORRECTION, dayTwo));
        commit(fixture, correction);
        PointMutationRecord offset = adjustment(correction.mutation().account().adjust(15, AdjustmentKind.CORRECTION, dayTwo));
        commit(fixture, offset);
        Instant expired = NOW.plusSeconds(369L * 86400);
        PointMutationRecord newPeriod = adjustment(offset.mutation().account().adjust(20, AdjustmentKind.NEW_EARN, expired));

        // When
        commit(fixture, newPeriod);

        // Then
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(newPeriod.mutation().account());
        Assertions.assertThat(fixture.transactionTemplate.<Optional<PointAccount>>execute(status ->
                fixture.accountRepository.findByIdForUpdate(memberId))).contains(newPeriod.mutation().account());
        Assertions.assertThat(fixture.jdbcClient.sql("SELECT adjustment_kind FROM point.point_operations WHERE operation_key = :key")
                .param("key", correction.operationKey()).query(String.class).single()).isEqualTo("CORRECTION");
        Assertions.assertThat(fixture.jdbcClient.sql("SELECT result_ref FROM point.point_operations WHERE operation_key = :key")
                .param("key", newPeriod.operationKey()).query(String.class).single()).isEqualTo(newPeriod.transactionIds().getLast().toString());
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(5);
        Assertions.assertThat(historyCount(fixture, memberId)).isEqualTo(6);
        PointMutationRecord repeated = adjustment(newPeriod.mutation().account().adjust(10, AdjustmentKind.NEW_EARN, expired));
        PointMutationRecord duplicate = new PointMutationRecord(repeated.mutation(), first.operationKey(), repeated.kind(),
                null, null, null, repeated.inputHash(), repeated.resultRef(), repeated.actorRef(), repeated.reason(),
                repeated.completedAt(), repeated.transactionIds());
        Assertions.assertThatThrownBy(() -> commit(fixture, duplicate)).isInstanceOf(DataAccessException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(newPeriod.mutation().account());
        Assertions.assertThat(operationCount(fixture, memberId)).isEqualTo(5);
    }

    @Test
    @DisplayName("調整のロールバックと由来改ざんを拒否する")
    void rejectsAdjustmentCorruptionAndRollsBack() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        UUID memberId = UUID.randomUUID();
        PointMutationRecord first = adjustment(PointAccount.empty(memberId).adjust(100, AdjustmentKind.NEW_EARN, NOW));

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.mutationRepository.save(first);
            throw new IllegalStateException("Synthetic rollback");
        })).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
        Assertions.assertThat(operationCount(fixture, memberId)).isZero();
        Assertions.assertThat(historyCount(fixture, memberId)).isZero();
        commit(fixture, first);
        fixture.jdbcClient.sql("UPDATE point.point_operations SET adjustment_kind = 'CORRECTION' WHERE operation_key = :key")
                .param("key", first.operationKey()).update();
        Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.execute(status ->
                fixture.accountRepository.findByIdForUpdate(memberId))).isInstanceOf(IllegalStateException.class);
    }

    private static PointMutationRecord adjustment(PointMutation mutation) {
        List<UUID> ids = mutation.ledger().stream().map(entry -> new UUID(0x0195f8ab12347000L,
                UUID.randomUUID().getLeastSignificantBits())).toList();
        return new PointMutationRecord(mutation, "fixture-" + UUID.randomUUID(), PointOperationKind.ADJUST,
                null, null, null, "a".repeat(64), ids.getLast().toString(),
                "fixture", "adjustment", mutation.ledger().getLast().occurredAt(), ids);
    }

    private static PointMutationRecord record(PointMutation mutation, PointOperationKind kind, Instant completedAt) {
        List<UUID> ids = mutation.ledger().stream().map(entry -> new UUID(0x0195f8ab12347000L,
                UUID.randomUUID().getLeastSignificantBits())).toList();
        return new PointMutationRecord(mutation, "fixture-" + UUID.randomUUID(), kind, "fixture-" + UUID.randomUUID(),
                UUID.randomUUID(), 2L, "a".repeat(64), mutation.account().memberId().toString(),
                "fixture", "fixture", completedAt, ids);
    }

    private static Long historyCount(PointPersistenceFixture fixture, UUID memberId) {
        return fixture.jdbcClient.sql("SELECT COUNT(*) FROM point.point_transactions WHERE member_id = :memberId").param("memberId", memberId).query(Long.class).single();
    }

    private static Long operationCount(PointPersistenceFixture fixture, UUID memberId) {
        return fixture.jdbcClient.sql("SELECT COUNT(*) FROM point.point_operations WHERE member_id = :memberId").param("memberId", memberId).query(Long.class).single();
    }
}
