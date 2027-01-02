package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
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

    private static PointMutationRecord record(PointMutation mutation, List<UUID> transactionIds) {
        return new PointMutationRecord(mutation, "fixture-operation", PointOperationKind.ORDER_SHIPPED, "fixture-business",
                UUID.randomUUID(), 2L, "a".repeat(64), "fixture-result", "fixture-actor", "fixture-reason",
                NOW, transactionIds);
    }
}
