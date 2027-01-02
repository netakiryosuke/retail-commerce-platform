package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointReservationOperation;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointReleaseMode;
import com.netakiryosuke.point.infrastructure.dao.PointReservationDao;
import com.netakiryosuke.point.infrastructure.dao.PointReservationOperationDao;
import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcPointReservationLookupIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("予約の一意条件・元操作を照会し、解除後も成功操作の根拠を保つ")
    void restoresReservationAndOriginalOperation() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        JdbcPointReservationRepository reservations = new JdbcPointReservationRepository(new PointReservationDao(fixture.jdbcClient));
        JdbcPointReservationOperationRepository operations =
                new JdbcPointReservationOperationRepository(new PointReservationOperationDao(fixture.jdbcClient));
        UUID member = UUID.randomUUID();
        UUID checkout = UUID.randomUUID();
        UUID attempt = UUID.randomUUID();
        UUID reservationId = newId();
        String key = "reserve:" + UUID.randomUUID();
        PointMutation earn = PointAccount.empty(member).earn(100, NOW);
        write(fixture, new PointMutationRecord(earn, UUID.randomUUID().toString(), PointOperationKind.ORDER_SHIPPED,
                UUID.randomUUID().toString(), UUID.randomUUID(), 1L, "a".repeat(64), "earned", "actor",
                "earn", NOW, List.of(newId())));
        PointMutation reserve = earn.account().reserve(reservationId, key, checkout, attempt, 30, true, NOW);
        write(fixture, new PointMutationRecord(reserve, key, PointOperationKind.RESERVE, null, null,
                null, "b".repeat(64), reservationId.toString(), "actor", "reserve", NOW, List.of(newId())));
        PointReservation original = reserve.account().reservations().getFirst();
        UUID otherMember = UUID.randomUUID();
        UUID otherCheckout = UUID.randomUUID();
        UUID otherAttempt = UUID.randomUUID();
        UUID otherReservationId = newId();
        String otherKey = "reserve:" + UUID.randomUUID();
        PointMutation otherEarn = PointAccount.empty(otherMember).earn(100, NOW);
        write(fixture, new PointMutationRecord(otherEarn, UUID.randomUUID().toString(), PointOperationKind.ORDER_SHIPPED,
                UUID.randomUUID().toString(), UUID.randomUUID(), 1L, "a".repeat(64), "earned", "actor",
                "earn", NOW, List.of(newId())));
        PointMutation otherReserve = otherEarn.account().reserve(otherReservationId, otherKey, otherCheckout, otherAttempt, 20, true, NOW);
        write(fixture, new PointMutationRecord(otherReserve, otherKey, PointOperationKind.RESERVE, null, null,
                null, "d".repeat(64), otherReservationId.toString(), "actor", "reserve", NOW, List.of(newId())));

        // When
        PointReservationOperation operation = operations.findById(key).orElseThrow();
        PointMutation release = reserve.account().releaseCompensation(reservationId, NOW.plusSeconds(1));
        String releaseKey = "release:" + UUID.randomUUID();
        write(fixture, new PointMutationRecord(release, releaseKey, PointOperationKind.RELEASE, null, null,
                null, "c".repeat(64), reservationId.toString(), "actor", "release", NOW.plusSeconds(1),
                List.of(newId()), NOW.plusSeconds(1), reservationId, PointReleaseMode.CHECKOUT_COMPENSATION, null));

        // Then
        Assertions.assertThat(operation.memberId()).isEqualTo(member);
        Assertions.assertThat(operation.inputHash()).isEqualTo("b".repeat(64));
        Assertions.assertThat(operation.targetReservationId()).isEqualTo(original.id());
        Assertions.assertThat(operation.accountVersionAfter()).isEqualTo(reserve.account().version());
        Assertions.assertThat(operations.findById(otherKey).orElseThrow().memberId()).isEqualTo(otherMember);
        Assertions.assertThat(operations.findById(key)).contains(operation);
        Assertions.assertThat(operations.findById(releaseKey).orElseThrow().kind()).isEqualTo(PointOperationKind.RELEASE);
        Assertions.assertThat(reservations.findById(reservationId)).contains(release.account().reservations().getFirst());
        Assertions.assertThat(reservations.findByCheckoutIdAndAttemptId(checkout, attempt))
                .isEqualTo(reservations.findById(reservationId));
        Assertions.assertThat(reservations.findByCheckoutIdAndAttemptId(checkout, UUID.randomUUID())).isEmpty();
        Assertions.assertThat(reservations.findByCheckoutIdAndAttemptId(checkout, otherAttempt)).isEmpty();
        Assertions.assertThat(reservations.findByCheckoutIdAndAttemptId(otherCheckout, attempt)).isEmpty();
        Assertions.assertThat(reservations.findByCheckoutIdAndAttemptId(otherCheckout, otherAttempt))
                .contains(otherReserve.account().reservations().getFirst());
        Assertions.assertThat(reservations.findById(UUID.randomUUID())).isEmpty();
        Assertions.assertThat(operations.findById(UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    @DisplayName("版なし確定結果の記録を未実行とも成功予約とも混同しない")
    void restoresVersionlessOperation() {
        // Given
        PointPersistenceFixture fixture = new PointPersistenceFixture();
        JdbcPointReservationOperationRepository operations =
                new JdbcPointReservationOperationRepository(new PointReservationOperationDao(fixture.jdbcClient));
        UUID member = UUID.randomUUID();
        String key = "reserve:" + UUID.randomUUID();
        fixture.jdbcClient.sql("""
                INSERT INTO point.point_operations
                    (operation_key, member_id, kind, input_hash, result_ref, completed_at)
                VALUES (:key, :memberId, 'reserve', :hash, :result, :completedAt)
                """)
                .param("key", key).param("memberId", member).param("hash", "a".repeat(64))
                .param("result", "fixture-rejection").param("completedAt", OffsetDateTime.parse("2027-01-01T00:00:00Z"))
                .update();

        // When
        PointReservationOperation operation = operations.findById(key).orElseThrow();

        // Then
        Assertions.assertThat(operation.resultRef()).isEqualTo("fixture-rejection");
        Assertions.assertThat(operation.accountVersionAfter()).isNull();
        Assertions.assertThat(operation.targetReservationId()).isNull();
        Assertions.assertThat(operation.memberId()).isEqualTo(member);
        Assertions.assertThat(operation.toString()).doesNotContain(key, operation.inputHash(), operation.resultRef());
    }

    private static void write(PointPersistenceFixture fixture, PointMutationRecord record) {
        fixture.transactionTemplate.executeWithoutResult(status -> fixture.mutationRepository.save(record));
    }

    private static UUID newId() {
        UUID id = UUID.randomUUID();
        return new UUID((id.getMostSignificantBits() & 0xffffffffffff0fffL) | 0x7000L, id.getLeastSignificantBits());
    }
}
