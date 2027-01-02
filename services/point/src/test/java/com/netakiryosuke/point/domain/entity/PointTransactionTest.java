package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointTransactionTest {
    private static final UUID ID = UUID.randomUUID();
    private static final UUID MEMBER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("操作先頭行と後続行の不透明参照を区別する")
    void validatesOperationReference() {
        // Given
        UUID first = UUID.randomUUID();
        // When
        PointTransaction firstRow = transaction(ID, 1, 100, "actor");
        PointTransaction laterRow = transaction(first, 2, -100, "actor");
        // Then
        Assertions.assertThat(firstRow.operationRef()).isEqualTo(ID);
        Assertions.assertThat(laterRow.operationRef()).isEqualTo(first);
        Assertions.assertThatThrownBy(() -> transaction(first, 1, 100, "actor"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> transaction(ID, 2, 100, "actor"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> transaction(null, 2, 100, "actor"))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("符号付き残高・最大値・正の順番と監査属性を直接構築時に検証する")
    void validatesStoredBusinessAttributes() {
        // Given
        String actor = "𠮷".repeat(128);
        // When
        PointTransaction valid = transaction(ID, 1, -PointAmounts.MAX, actor);
        // Then
        Assertions.assertThat(valid.balanceDelta()).isEqualTo(-PointAmounts.MAX);
        Assertions.assertThat(valid.actorRef()).isEqualTo(actor);
        Assertions.assertThat(valid.toString()).doesNotContain(actor, MEMBER_ID.toString());
        Assertions.assertThatThrownBy(() -> transaction(ID, 1, PointAmounts.MAX + 1, "actor"))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> transaction(ID, 0, 100, "actor"))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> transaction(ID, 1, 100, actor + "字"))
                .isInstanceOf(ConstraintViolationException.class);
    }

    private static PointTransaction transaction(UUID operationRef, int sequence, long balanceDelta, String actorRef) {
        return new PointTransaction(ID, MEMBER_ID, PointTransactionKind.ADJUST, balanceDelta, 0,
                0, 0, balanceDelta, 0, null, NOW, operationRef, sequence, actorRef, "MANUAL");
    }
}
