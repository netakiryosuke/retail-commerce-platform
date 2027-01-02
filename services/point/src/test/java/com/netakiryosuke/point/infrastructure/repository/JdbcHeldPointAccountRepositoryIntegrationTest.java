package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.infrastructure.dao.PointAccountDao;
import com.netakiryosuke.point.infrastructure.dao.PointMutationDao;
import com.netakiryosuke.point.infrastructure.dto.PointAccountHistoryRow;
import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcHeldPointAccountRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EXPIRED = Instant.parse("2028-01-01T15:00:00Z");
    private final PointPersistenceFixture fixture = new PointPersistenceFixture();
    private final PointMutationDao pointMutationDao = new PointMutationDao(fixture.jdbcClient);

    @Test
    @DisplayName("予約保護原資を実履歴から復元し取消・旧世代失効・新付与を正確に区別する")
    void restoresHeldPrincipalAcrossEpochs() {
        // Given
        UUID memberId = UUID.randomUUID();
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount held = seedHeld(memberId);
            PointMutation revoked = held.revoke(50, NOW.plusSeconds(1));
            persistMovement(revoked, "ReturnRefunded");
            PointMutation renewed = revoked.account().earn(40, EXPIRED);
            persistMovement(renewed, "OrderShipped");

            PointAccount restored = fixture.accountRepository.findById(memberId).orElseThrow();

            Assertions.assertThat(restored).isEqualTo(renewed.account());
            Assertions.assertThat(restored.currentEpoch()).isEqualTo(2L);
            Assertions.assertThat(restored.validityPeriods().getFirst().closedAt()).isEqualTo(EXPIRED);
            Assertions.assertThat(restored.reservations().getFirst().epoch()).isEqualTo(1);
            Assertions.assertThat(restored.reservations().getFirst().protectedPrincipal()).isEqualTo(50);
            Assertions.assertThat(restored.reserved()).isEqualTo(80);
            Assertions.assertThat(restored.availableAt(EXPIRED, true)).isEqualTo(10);
            Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(memberId)).contains(restored);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("HELDの予約数量と原資を保持したまま未記録失効後の利用可能のみ0とする")
    void restoresHeldBeforeRecordedExpiry() {
        // Given
        UUID memberId = UUID.randomUUID();
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount held = seedHeld(memberId);

            PointAccount restored = fixture.accountRepository.findById(memberId).orElseThrow();

            Assertions.assertThat(restored).isEqualTo(held);
            Assertions.assertThat(restored.availableAt(NOW, true)).isEqualTo(20);
            Assertions.assertThat(restored.availableAt(EXPIRED, true)).isZero();
            Assertions.assertThat(restored.balance()).isEqualTo(100);
            Assertions.assertThat(restored.validityPeriods().getFirst().closedAt()).isNull();
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("原資履歴が欠落した予約は通常照会で再生せず更新ロック時に拒否する")
    void rejectsMissingPrincipalHistory() {
        // Given
        UUID memberId = UUID.randomUUID();
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount held = seedHeld(memberId);
            fixture.jdbcClient.sql("""
                    DELETE FROM point.point_reservation_principal_changes WHERE reservation_id = :id
                    """)
                    .param("id", held.reservations().getFirst().id()).update();

            Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(held);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("原資差分の結果と現在予約原資の不一致を更新ロック時に拒否する")
    void rejectsInvalidPrincipalHistory() {
        // Given
        UUID memberId = UUID.randomUUID();
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount held = seedHeld(memberId);
            fixture.jdbcClient.sql("""
                    UPDATE point.point_reservation_principal_changes
                    SET principal_delta = 79, resulting_principal = 79
                    WHERE reservation_id = :id
                    """)
                    .param("id", held.reservations().getFirst().id()).update();

            Assertions.assertThat(fixture.accountRepository.findById(memberId)).contains(held);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("他会員の原資履歴・注文固定済み・終端予約を推測補完せず拒否する")
    void rejectsUnsupportedReservationStateAndForeignHistory() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID otherMemberId = UUID.randomUUID();
        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            PointAccount held = seedHeld(memberId);
            PointAccount other = seedHeld(otherMemberId);
            UUID reservationId = held.reservations().getFirst().id();
            UUID otherReservationId = other.reservations().getFirst().id();

            fixture.jdbcClient.sql("""
                    UPDATE point.point_reservations SET order_id = :orderId WHERE id = :id
                    """)
                    .param("orderId", UUID.randomUUID())
                    .param("id", reservationId).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            fixture.jdbcClient.sql("""
                    UPDATE point.point_reservations SET order_id = NULL, state = 'RELEASED',
                        protected_principal = 0 WHERE id = :id
                    """)
                    .param("id", reservationId).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findById(memberId))
                    .isInstanceOf(IllegalStateException.class);
            fixture.jdbcClient.sql("""
                    UPDATE point.point_reservations SET state = 'HELD', protected_principal = 80 WHERE id = :id
                    """)
                    .param("id", reservationId).update();
            fixture.jdbcClient.sql("""
                    UPDATE point.point_reservation_principal_changes SET reservation_id = :otherId
                    WHERE reservation_id = :id
                    """)
                    .param("otherId", otherReservationId)
                    .param("id", reservationId).update();
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(memberId))
                    .isInstanceOf(IllegalStateException.class);
            Assertions.assertThatThrownBy(() -> fixture.accountRepository.findByIdForUpdate(otherMemberId))
                    .isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("実PGのクラスマッピングで口座なし・ゼロ口座・期限のみ・予約行のnullと実値0を区別する")
    void classMapsActualAccountRows() {
        // Given
        PointAccountDao dao = new PointAccountDao(fixture.jdbcClient);
        UUID emptyMemberId = UUID.randomUUID();
        UUID earnedMemberId = UUID.randomUUID();
        UUID heldMemberId = UUID.randomUUID();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            Assertions.assertThat(dao.selectById(emptyMemberId)).isEmpty();
            Assertions.assertThat(dao.lockById(emptyMemberId)).isEmpty();
            pointMutationDao.insertAccount(PointAccount.empty(emptyMemberId));
            PointAccountRow empty = dao.selectById(emptyMemberId).getFirst();
            Assertions.assertThat(empty.memberId()).isEqualTo(emptyMemberId);
            Assertions.assertThat(empty.balance()).isZero();
            Assertions.assertThat(empty.version()).isZero();
            Assertions.assertThat(empty.currentEpoch()).isNull();
            Assertions.assertThat(empty.firstEarnedPoints()).isNull();
            Assertions.assertThat(empty.reservationId()).isNull();
            Assertions.assertThat(empty.protectedPrincipal()).isNull();
            Assertions.assertThat(fixture.accountRepository.findById(emptyMemberId)).contains(PointAccount.empty(emptyMemberId));
            Assertions.assertThat(dao.lockById(emptyMemberId)).contains(emptyMemberId);
            List<PointAccountHistoryRow> emptyHistory = dao.selectHistoryById(emptyMemberId);
            Assertions.assertThat(emptyHistory).hasSize(1);
            Assertions.assertThat(emptyHistory.getFirst().transactionId()).isNull();
            Assertions.assertThat(emptyHistory.getFirst().sequence()).isNull();
            Assertions.assertThat(emptyHistory.getFirst().balanceDelta()).isNull();
            Assertions.assertThat(emptyHistory.getFirst().reservationVersion()).isNull();
            Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(emptyMemberId)).contains(PointAccount.empty(emptyMemberId));

            PointAccount initial = PointAccount.empty(earnedMemberId);
            pointMutationDao.insertAccount(initial);
            PointMutation earned = initial.earn(100, NOW);
            persistMovement(earned, "OrderShipped");
            List<PointAccountRow> periodRows = dao.selectById(earnedMemberId);
            Assertions.assertThat(periodRows).hasSize(1);
            PointAccountRow period = periodRows.getFirst();
            Assertions.assertThat(period.memberId()).isEqualTo(earnedMemberId);
            Assertions.assertThat(period.periodEpoch()).isEqualTo(1L);
            Assertions.assertThat(period.openedAt().toInstant()).isEqualTo(NOW);
            Assertions.assertThat(period.firstEarnedAt().toInstant()).isEqualTo(NOW);
            Assertions.assertThat(period.firstEarnCompletedAt().toInstant()).isEqualTo(NOW);
            Assertions.assertThat(period.firstEarnedPoints()).isEqualTo(100L);
            Assertions.assertThat(period.firstEarnVersion()).isEqualTo(1L);
            Assertions.assertThat(period.amount()).isNull();
            Assertions.assertThat(period.reservationVersion()).isNull();
            Assertions.assertThat(fixture.accountRepository.findById(earnedMemberId)).contains(earned.account());

            PointAccount held = seedHeld(heldMemberId);
            List<PointAccountRow> heldRows = dao.selectById(heldMemberId);
            Assertions.assertThat(heldRows).hasSize(2);
            Assertions.assertThat(heldRows.getFirst().periodEpoch()).isEqualTo(1L);
            PointAccountRow reservation = heldRows.getLast();
            Assertions.assertThat(reservation.periodEpoch()).isNull();
            Assertions.assertThat(reservation.firstEarnedPoints()).isNull();
            Assertions.assertThat(reservation.reservationId()).isEqualTo(held.reservations().getFirst().id());
            Assertions.assertThat(reservation.reservedAt().toInstant()).isEqualTo(NOW);
            Assertions.assertThat(reservation.amount()).isEqualTo(80L);
            Assertions.assertThat(reservation.protectedPrincipal()).isEqualTo(80L);
            Assertions.assertThat(reservation.reservationEpoch()).isEqualTo(1L);
            Assertions.assertThat(reservation.reservationVersion()).isZero();
            Assertions.assertThat(reservation.toString()).isEqualTo("PointAccountRow[redacted]");

            PointMutation revoked = held.revoke(100, NOW.plusSeconds(1));
            persistMovement(revoked, "ReturnRefunded");
            PointAccountRow exhausted = dao.selectById(heldMemberId).getLast();
            Assertions.assertThat(exhausted.protectedPrincipal()).isZero();
            Assertions.assertThat(exhausted.reservationVersion()).isEqualTo(1L);
            Assertions.assertThat(fixture.accountRepository.findById(heldMemberId)).contains(revoked.account());
            Assertions.assertThat(dao.lockById(heldMemberId)).contains(heldMemberId);
            List<PointAccountHistoryRow> history = dao.selectHistoryById(heldMemberId);
            Assertions.assertThat(history).extracting(PointAccountHistoryRow::transactionKind)
                    .containsExactly("EARN", "RESERVE", "REVOKE");
            Assertions.assertThat(history.getFirst().occurredAt().toInstant()).isEqualTo(NOW);
            Assertions.assertThat(history.getFirst().accountVersionAfter()).isEqualTo(1L);
            Assertions.assertThat(history.getFirst().principalDelta()).isNull();
            Assertions.assertThat(history.get(1).balanceDelta()).isZero();
            Assertions.assertThat(history.get(1).principalDelta()).isEqualTo(80L);
            Assertions.assertThat(history.getLast().resultingPrincipal()).isZero();
            Assertions.assertThat(history.getLast().protectedPrincipal()).isZero();
            Assertions.assertThat(history.getLast().reservationVersion()).isEqualTo(1L);
            Assertions.assertThat(history.getLast().toString()).isEqualTo("PointAccountHistoryRow[redacted]");
            Assertions.assertThat(fixture.accountRepository.findByIdForUpdate(heldMemberId)).contains(revoked.account());
            status.setRollbackOnly();
        });
    }

    private PointAccount seedHeld(UUID memberId) {
        PointAccount empty = PointAccount.empty(memberId);
        pointMutationDao.insertAccount(empty);
        PointMutation earned = empty.earn(100, NOW);
        persistMovement(earned, "OrderShipped");
        PointMutation held = earned.account().reserve(newId(), key(), UUID.randomUUID(), UUID.randomUUID(),
                80, true, NOW);
        persistMovement(held, "reserve");
        return held.account();
    }

    private void persistMovement(PointMutation mutation, String kind) {
        PointAccount before = mutation.before();
        PointAccount after = mutation.account();
        String operationKey = key();
        boolean event = !Objects.equals(kind, "reserve");
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_operations
                    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
                     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at,
                     operation_occurred_at, target_reservation_id)
                VALUES (:operationKey, :memberId, :memberId, :beforeVersion, :afterVersion,
                        :kind, :businessKey, :orderId, :orderSequence, :inputHash, :resultRef, :completedAt,
                        :operationOccurredAt, :targetReservationId)
                """)
                .param("operationKey", operationKey)
                .param("memberId", after.memberId())
                .param("beforeVersion", before.version())
                .param("afterVersion", after.version())
                .param("kind", kind)
                .param("businessKey", event ? key() : null, Types.VARCHAR)
                .param("orderId", event ? UUID.randomUUID() : null, Types.OTHER)
                .param("orderSequence", event ? 2L : null, Types.BIGINT)
                .param("inputHash", "a".repeat(64))
                .param("resultRef", after.memberId().toString())
                .param("completedAt", mutation.ledger().getLast().occurredAt().atOffset(ZoneOffset.UTC))
                .param("operationOccurredAt", mutation.ledger().getLast().occurredAt().atOffset(ZoneOffset.UTC))
                .param("targetReservationId", event ? null : mutation.ledger().getLast().principalChanges().getFirst().reservationId(), Types.OTHER)
                .update();

        for (PointValidityPeriod period : after.validityPeriods()) {
            PointValidityPeriod existing = before.validityPeriods().stream()
                    .filter(candidate -> candidate.epoch() == period.epoch()).findFirst().orElse(null);
            if (existing == null) {
                pointMutationDao.insertPeriod(after.memberId(), period);
            } else if (!existing.equals(period)) {
                pointMutationDao.updatePeriod(after.memberId(), period);
            }
        }
        for (PointReservation reservation : after.reservations()) {
            if (before.reservations().stream().noneMatch(previous -> previous.id().equals(reservation.id()))) {
                insertReservation(reservation);
            } else {
                fixture.jdbcClient.sql("""
                        UPDATE point.point_reservations SET protected_principal = :principal, version = :version
                        WHERE id = :id
                        """)
                        .param("principal", reservation.protectedPrincipal())
                        .param("version", reservation.version())
                        .param("id", reservation.id()).update();
            }
        }
        for (int index = 0; index < mutation.ledger().size(); index++) {
            insertTransaction(after.memberId(), operationKey, index + 1, mutation.ledger().get(index));
        }
        pointMutationDao.updateAccount(after, before.version());
    }

    private void insertReservation(PointReservation reservation) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_reservations
                    (id, member_id, reservation_key, checkout_id, attempt_id, amount, protected_principal,
                     reserved_at, epoch, state, version)
                VALUES (:id, :memberId, :key, :checkoutId, :attemptId, :amount, :principal,
                        :reservedAt, :epoch, :state, :version)
                """)
                .param("id", reservation.id())
                .param("memberId", reservation.memberId())
                .param("key", reservation.reservationKey())
                .param("checkoutId", reservation.checkoutId())
                .param("attemptId", reservation.attemptId())
                .param("amount", reservation.amount())
                .param("principal", reservation.protectedPrincipal())
                .param("reservedAt", reservation.reservedAt().atOffset(ZoneOffset.UTC))
                .param("epoch", reservation.epoch())
                .param("state", reservation.state().name())
                .param("version", reservation.version()).update();
    }

    private void insertTransaction(UUID memberId, String operationKey, int sequence, PointLedgerDelta delta) {
        UUID id = newId();
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_transactions
                    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta,
                     available_principal_delta, realized_debt_delta, resulting_balance, resulting_reserved,
                     epoch, occurred_at, actor_ref, reason)
                VALUES (:id, :memberId, :operationKey, :sequence, :kind, :balanceDelta, :reservedDelta,
                        :principalDelta, :debtDelta, :resultingBalance, :resultingReserved, :epoch,
                        :occurredAt, 'fixture', 'fixture')
                """)
                .param("id", id)
                .param("memberId", memberId)
                .param("operationKey", operationKey)
                .param("sequence", sequence)
                .param("kind", delta.kind().name())
                .param("balanceDelta", delta.balanceDelta())
                .param("reservedDelta", delta.reservedDelta())
                .param("principalDelta", delta.availablePrincipalDelta())
                .param("debtDelta", delta.realizedDebtDelta())
                .param("resultingBalance", delta.resultingBalance())
                .param("resultingReserved", delta.resultingReserved())
                .param("epoch", delta.epoch(), Types.BIGINT)
                .param("occurredAt", delta.occurredAt().atOffset(ZoneOffset.UTC)).update();
        for (PointLedgerDelta.PrincipalChange change : delta.principalChanges()) {
            fixture.jdbcClient.sql("""
                    INSERT INTO point.point_reservation_principal_changes
                        (transaction_id, reservation_id, principal_delta, resulting_principal)
                    VALUES (:transactionId, :reservationId, :delta, :resultingPrincipal)
                    """)
                    .param("transactionId", id)
                    .param("reservationId", change.reservationId())
                    .param("delta", change.principalDelta())
                    .param("resultingPrincipal", change.resultingPrincipal()).update();
        }
    }

    private static String key() {
        return "fixture-" + UUID.randomUUID();
    }

    private static UUID newId() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
