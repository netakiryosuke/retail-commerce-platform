package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class PointReservationSchemaIntegrationTest {
    private static final OffsetDateTime NOW = Instant.parse("2027-01-01T00:00:00Z").atOffset(ZoneOffset.UTC);
    private static final long MAX = 9007199254740991L;
    private final PointPersistenceFixture fixture = new PointPersistenceFixture();

    @Test
    @DisplayName("予約と対応する原資差分を保存でき、注文取消済みの参照を再利用できる")
    void storesReservationAndPrincipalChange() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID transactionId = UUID.randomUUID();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            seedAccount(memberId);
            insertReservation(reservationId, memberId, key(), UUID.randomUUID(), UUID.randomUUID(),
                    orderId, 100, 70, 1, "HELD", 0);
            insertReservation(UUID.randomUUID(), memberId, key(), UUID.randomUUID(), UUID.randomUUID(),
                    orderId, 100, 0, 1, "RELEASED", 1);
            insertTransaction(transactionId, memberId, reservationId);
            insertPrincipalChange(transactionId, reservationId, 70, 70);
            Assertions.assertThat(fixture.jdbcClient.sql("""
                    SELECT protected_principal FROM point.point_reservations WHERE id = :id
                    """).param("id", reservationId).query(Long.class).single()).isEqualTo(70);
            Assertions.assertThat(fixture.jdbcClient.sql("""
                    SELECT resulting_principal FROM point.point_reservation_principal_changes
                    WHERE transaction_id = :transactionId AND reservation_id = :reservationId
                    """).param("transactionId", transactionId).param("reservationId", reservationId)
                    .query(Long.class).single()).isEqualTo(70);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.accountRepository.findById(memberId)).isEmpty();
    }

    @Test
    @DisplayName("予約キー・Checkoutと試行の組・未解放注文の重複をDBで拒否する")
    void rejectsDuplicateReservationIdentity() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID checkoutId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String reservationKey = key();

        // When・Then
        rejectReservation(memberId, () -> {
            insertReservation(UUID.randomUUID(), memberId, reservationKey, checkoutId, attemptId,
                    orderId, 1, 1, 1, "HELD", 0);
            insertReservation(UUID.randomUUID(), memberId, reservationKey, UUID.randomUUID(), UUID.randomUUID(),
                    null, 1, 1, 1, "HELD", 0);
        });
        rejectReservation(memberId, () -> {
            insertReservation(UUID.randomUUID(), memberId, reservationKey, checkoutId, attemptId,
                    orderId, 1, 1, 1, "HELD", 0);
            insertReservation(UUID.randomUUID(), memberId, key(), checkoutId, attemptId,
                    null, 1, 1, 1, "HELD", 0);
        });
        rejectReservation(memberId, () -> {
            insertReservation(UUID.randomUUID(), memberId, reservationKey, checkoutId, attemptId,
                    orderId, 1, 1, 1, "HELD", 0);
            insertReservation(UUID.randomUUID(), memberId, key(), UUID.randomUUID(), UUID.randomUUID(),
                    orderId, 1, 0, 1, "CONSUMED", 1);
        });
    }

    @Test
    @DisplayName("不正な金額・世代・状態・版・終端原資と消費時の注文欠落をDBで拒否する")
    void rejectsInvalidReservationRows() {
        // Given
        UUID memberId = UUID.randomUUID();

        // When・Then
        rejectReservation(memberId, () -> insertReservation(memberId, 0, 0, 1, "HELD", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, MAX + 1, 1, 1, "HELD", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, 2, 1, "HELD", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, -1, 1, "HELD", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, 1, 2, "HELD", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, 1, 1, "UNKNOWN", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, 1, 1, "RELEASED", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, 0, 1, "CONSUMED", 0));
        rejectReservation(memberId, () -> insertReservation(memberId, 1, 1, 1, "HELD", -1));
    }

    @Test
    @DisplayName("原資差分の複合主キー・参照欠損・ゼロ差分・前後範囲不正をDBで拒否する")
    void rejectsInvalidPrincipalChanges() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID transactionId = UUID.randomUUID();

        // When・Then
        rejectPrincipalChange(memberId, reservationId, transactionId, () -> {
            insertPrincipalChange(transactionId, reservationId, 1, 1);
            insertPrincipalChange(transactionId, reservationId, -1, 0);
        });
        rejectPrincipalChange(memberId, reservationId, transactionId,
                () -> insertPrincipalChange(UUID.randomUUID(), reservationId, 1, 1));
        rejectPrincipalChange(memberId, reservationId, transactionId,
                () -> insertPrincipalChange(transactionId, UUID.randomUUID(), 1, 1));
        rejectPrincipalChange(memberId, reservationId, transactionId,
                () -> insertPrincipalChange(transactionId, reservationId, 0, 0));
        rejectPrincipalChange(memberId, reservationId, transactionId,
                () -> insertPrincipalChange(transactionId, reservationId, 2, 1));
        rejectPrincipalChange(memberId, reservationId, transactionId,
                () -> insertPrincipalChange(transactionId, reservationId, -1, MAX));
        rejectPrincipalChange(memberId, reservationId, transactionId,
                () -> insertPrincipalChange(transactionId, reservationId, 1, MAX + 1));
    }

    private void rejectReservation(UUID memberId, Runnable invalidInsert) {
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            seedAccount(memberId);
            invalidInsert.run();
        })).isInstanceOf(DataAccessException.class);
    }

    private void rejectPrincipalChange(UUID memberId, UUID reservationId, UUID transactionId, Runnable invalidInsert) {
        rejectReservation(memberId, () -> {
            insertReservation(reservationId, memberId, key(), UUID.randomUUID(), UUID.randomUUID(),
                    null, 100, 70, 1, "HELD", 0);
            insertTransaction(transactionId, memberId, reservationId);
            invalidInsert.run();
        });
    }

    private void seedAccount(UUID memberId) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_accounts
                    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
                VALUES (:memberId, 0, 0, 0, 0, 'ACTIVE', 0, 1)
                """).param("memberId", memberId).update();
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_validity_periods (member_id, epoch, last_earned_on, valid_through)
                VALUES (:memberId, 1, DATE '2027-01-01', DATE '2028-01-01')
                """).param("memberId", memberId).update();
    }

    private void insertReservation(UUID memberId, long amount, long principal, long epoch, String state, long version) {
        insertReservation(UUID.randomUUID(), memberId, key(), UUID.randomUUID(), UUID.randomUUID(),
                null, amount, principal, epoch, state, version);
    }

    private void insertReservation(UUID id, UUID memberId, String reservationKey, UUID checkoutId, UUID attemptId,
            UUID orderId, long amount, long principal, long epoch, String state, long version) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_reservations
                    (id, member_id, reservation_key, checkout_id, attempt_id, order_id, amount,
                     protected_principal, reserved_at, epoch, state, version)
                VALUES (:id, :memberId, :reservationKey, :checkoutId, :attemptId, :orderId, :amount,
                        :principal, :reservedAt, :epoch, :state, :version)
                """).param("id", id).param("memberId", memberId).param("reservationKey", reservationKey)
                .param("checkoutId", checkoutId).param("attemptId", attemptId).param("orderId", orderId)
                .param("amount", amount).param("principal", principal).param("reservedAt", NOW)
                .param("epoch", epoch).param("state", state).param("version", version).update();
    }

    private void insertTransaction(UUID transactionId, UUID memberId, UUID reservationId) {
        String operationKey = key();
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_operations
                    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
                     kind, input_hash, result_ref, completed_at, operation_occurred_at, target_reservation_id)
                VALUES (:operationKey, :memberId, :memberId, 0, 1, 'reserve', :inputHash, :resultRef, :completedAt, :completedAt, :reservationId)
                """).param("operationKey", operationKey).param("memberId", memberId).param("inputHash", "a".repeat(64))
                .param("resultRef", transactionId.toString()).param("completedAt", NOW)
                .param("reservationId", reservationId).update();
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_transactions
                    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta,
                     available_principal_delta, realized_debt_delta, resulting_balance, resulting_reserved,
                     epoch, occurred_at, actor_ref, reason)
                VALUES (:transactionId, :memberId, :operationKey, 1, 'RESERVE', 0, 100, -70, 0, 70, 100,
                        1, :occurredAt, 'fixture', 'fixture')
                """).param("transactionId", transactionId).param("memberId", memberId).param("operationKey", operationKey)
                .param("occurredAt", NOW).update();
    }

    private void insertPrincipalChange(UUID transactionId, UUID reservationId, long delta, long principal) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_reservation_principal_changes
                    (transaction_id, reservation_id, principal_delta, resulting_principal)
                VALUES (:transactionId, :reservationId, :delta, :principal)
                """).param("transactionId", transactionId).param("reservationId", reservationId)
                .param("delta", delta).param("principal", principal).update();
    }

    private static String key() {
        return "fixture-" + UUID.randomUUID();
    }
}
