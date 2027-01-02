package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointReleaseMode;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointMutationRecordTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final UUID TRANSACTION_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");

    @Test
    @DisplayName("付与の永続化記録は履歴IDを固定し、識別子を文字列表現へ露出させない")
    void acceptsAccountOnlyEarn() {
        // Given
        PointMutation mutation = PointAccount.empty(UUID.randomUUID()).earn(10, NOW);

        // When
        PointMutationRecord record = record(mutation, List.of(TRANSACTION_ID));

        // Then
        Assertions.assertThat(record.transactionIds()).containsExactly(TRANSACTION_ID);
        Assertions.assertThat(record.mutation()).isEqualTo(mutation);
        Assertions.assertThat(record.toString()).isEqualTo("PointMutationRecord[redacted]");
    }

    @Test
    @DisplayName("操作種別の不一致と履歴IDの不一致を拒否する")
    void rejectsUnsupportedMovementAndIdMismatch() {
        // Given
        PointAccount account = PointAccount.empty(UUID.randomUUID()).earn(100, NOW).account();
        PointMutation reservation = account.reserve(TRANSACTION_ID, "fixture-reservation", UUID.randomUUID(),
                UUID.randomUUID(), 10, true, NOW);
        PointMutation earn = account.earn(10, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> record(reservation, List.of(TRANSACTION_ID)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> record(earn, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("永続化の必須識別子が空文字または上限超過なら拒否する")
    void rejectsEmptyOrOversizedMetadata() {
        // Given
        PointMutation mutation = PointAccount.empty(UUID.randomUUID()).earn(10, NOW);

        // When・Then
        for (String key : List.of("", "x".repeat(129))) {
            Assertions.assertThatThrownBy(() -> new PointMutationRecord(mutation, key, PointOperationKind.ORDER_SHIPPED,
                    "fixture-business", UUID.randomUUID(), 2L, "a".repeat(64), "fixture-result",
                    "fixture-actor", "fixture-reason", NOW, List.of(TRANSACTION_ID)))
                    .isInstanceOf(ConstraintViolationException.class);
        }
    }

    @Test
    @DisplayName("同期予約は注文ID・注文通番なしで保存し、イベント操作では必須とする")
    void validatesSynchronousReservationMetadata() {
        // Given
        PointAccount account = PointAccount.empty(UUID.randomUUID()).earn(100, NOW).account();
        PointMutation reservation = account.reserve(TRANSACTION_ID, "fixture-reservation",
                UUID.randomUUID(), UUID.randomUUID(), 10, true, NOW);
        PointMutation earn = account.earn(10, NOW);

        // When・Then
        PointMutationRecord record = new PointMutationRecord(reservation, "fixture-reserve", PointOperationKind.RESERVE,
                null, null, null, "a".repeat(64), "result", "actor", "reason", NOW, List.of(TRANSACTION_ID));
        Assertions.assertThat(record.orderId()).isNull();
        Assertions.assertThat(record.orderSequence()).isNull();
        Assertions.assertThatThrownBy(() -> new PointMutationRecord(reservation, "fixture-reserve", PointOperationKind.RESERVE,
                null, UUID.randomUUID(), 2L, "a".repeat(64), "result", "actor", "reason", NOW, List.of(TRANSACTION_ID)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutationRecord(earn, "fixture-earn", PointOperationKind.ORDER_SHIPPED,
                null, null, null, "a".repeat(64), "result", "actor", "reason", NOW, List.of(TRANSACTION_ID)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("台帳なし注文固定の実行時刻・対象・注文・初回通番を検証し再固定を拒否する")
    void validatesBindingEvidence() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        PointAccount earned = PointAccount.empty(memberId).earn(100, NOW).account();
        PointAccount held = earned.reserve(TRANSACTION_ID, "fixture-reservation", UUID.randomUUID(),
                UUID.randomUUID(), 10, true, NOW).account();
        PointReservation reservation = held.reservations().getFirst();
        PointMutation binding = held.bindOrder(reservation.id(), orderId, memberId, reservation.checkoutId(),
                reservation.amount(), NOW);

        // When・Then
        Assertions.assertThat(bindingRecord(binding, orderId, 1L, NOW, reservation.id()).transactionIds()).isEmpty();
        Assertions.assertThatThrownBy(() -> bindingRecord(binding, orderId, 1L, NOW.minusSeconds(1), reservation.id()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> bindingRecord(binding, UUID.randomUUID(), 1L, NOW, reservation.id()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> bindingRecord(binding, orderId, 2L, NOW, reservation.id()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> bindingRecord(binding, orderId, 1L, NOW, UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        PointMutation repeated = binding.account().bindOrder(reservation.id(), orderId, memberId,
                reservation.checkoutId(), reservation.amount(), NOW);
        Assertions.assertThatThrownBy(() -> bindingRecord(repeated, orderId, 1L, NOW, reservation.id()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("解除の操作根拠が対象予約・取消理由・注文IDと一致する場合だけ保存できる")
    void validatesReleaseEvidence() {
        // Given
        PointAccount earned = PointAccount.empty(UUID.randomUUID()).earn(100, NOW).account();
        PointAccount held = earned.reserve(TRANSACTION_ID, "fixture-reservation", UUID.randomUUID(),
                UUID.randomUUID(), 10, true, NOW).account();
        UUID orderId = UUID.randomUUID();
        PointMutation release = held.releaseOrder(TRANSACTION_ID, orderId, NOW);

        // When・Then
        Assertions.assertThat(releaseRecord(release, PointReleaseMode.ORDER_CANCELLED, orderId).targetOrderId())
                .isEqualTo(orderId);
        Assertions.assertThatThrownBy(() -> releaseRecord(release, PointReleaseMode.ORDER_CANCELLED, UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> releaseRecord(release, PointReleaseMode.CHECKOUT_COMPENSATION, null))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> releaseRecord(release, PointReleaseMode.ORDER_CANCELLED, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("調整の結果参照は実ADJUST行を指し、由来を自動付与に変換しない")
    void validatesAdjustmentEvidence() {
        // Given
        PointAccount initial = PointAccount.empty(UUID.randomUUID());
        PointMutation adjustment = initial.adjust(100, AdjustmentKind.NEW_EARN, NOW);

        // When・Then
        Assertions.assertThat(new PointMutationRecord(adjustment, "fixture-adjust", PointOperationKind.ADJUST,
                null, null, null, "a".repeat(64), TRANSACTION_ID.toString(),
                "actor", "reason", NOW, List.of(TRANSACTION_ID)).mutation().adjustmentKind())
                .isEqualTo(AdjustmentKind.NEW_EARN);
        Assertions.assertThatThrownBy(() -> new PointMutationRecord(adjustment, "fixture-adjust", PointOperationKind.ADJUST,
                null, null, null, "a".repeat(64), UUID.randomUUID().toString(),
                "actor", "reason", NOW, List.of(TRANSACTION_ID))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> record(adjustment, List.of(TRANSACTION_ID))).isInstanceOf(IllegalArgumentException.class);
    }

    private static PointMutationRecord releaseRecord(PointMutation mutation, PointReleaseMode mode, UUID orderId) {
        return new PointMutationRecord(mutation, "fixture-operation", PointOperationKind.RELEASE, null,
                null, null, "a".repeat(64), "fixture-result", "fixture-actor", "fixture-reason",
                NOW, List.of(TRANSACTION_ID), NOW, TRANSACTION_ID, mode, orderId);
    }

    private static PointMutationRecord bindingRecord(PointMutation mutation, UUID orderId, long sequence,
            Instant occurredAt, UUID reservationId) {
        return new PointMutationRecord(mutation, "fixture-operation", PointOperationKind.ORDER_ACCEPTED, "fixture-business",
                orderId, sequence, "a".repeat(64), "fixture-result", "fixture-actor", "fixture-reason",
                NOW, List.of(), occurredAt, reservationId);
    }

    private static PointMutationRecord record(PointMutation mutation, List<UUID> transactionIds) {
        return new PointMutationRecord(mutation, "fixture-operation", PointOperationKind.ORDER_SHIPPED, "fixture-business",
                UUID.randomUUID(), 2L, "a".repeat(64), "fixture-result", "fixture-actor", "fixture-reason",
                NOW, transactionIds);
    }
}
