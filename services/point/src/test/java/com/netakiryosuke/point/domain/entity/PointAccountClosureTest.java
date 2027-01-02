package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.PointAccountClosureState;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointAccountClosureTest {
    private static final UUID REQUEST_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID MEMBER_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("準備からの確定は退会IDと会員IDを維持し、再送では確定時刻を変更しない")
    void commitsOnce() {
        // Given
        PointAccountClosure prepared = PointAccountClosure.prepare(REQUEST_ID, MEMBER_ID, NOW);

        // When
        PointAccountClosure committed = prepared.commit(NOW.plusSeconds(1));

        // Then
        Assertions.assertThat(prepared.state()).isEqualTo(PointAccountClosureState.PREPARED);
        Assertions.assertThat(committed.state()).isEqualTo(PointAccountClosureState.COMMITTED);
        Assertions.assertThat(committed.requestId()).isEqualTo(REQUEST_ID);
        Assertions.assertThat(committed.memberId()).isEqualTo(MEMBER_ID);
        Assertions.assertThat(committed.updatedAt()).isEqualTo(NOW.plusSeconds(1));
        Assertions.assertThat(committed.commit(NOW.plusSeconds(2))).isSameAs(committed);
        Assertions.assertThatThrownBy(() -> committed.abort(NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("未確定準備の取消だけが成立し、逆順の確定と取消前時刻を拒否する")
    void abortsOnce() {
        // Given
        PointAccountClosure prepared = PointAccountClosure.prepare(REQUEST_ID, MEMBER_ID, NOW);

        // When
        PointAccountClosure aborted = prepared.abort(NOW.plusSeconds(1));

        // Then
        Assertions.assertThat(aborted.state()).isEqualTo(PointAccountClosureState.ABORTED);
        Assertions.assertThat(aborted.abort(NOW.plusSeconds(2))).isSameAs(aborted);
        Assertions.assertThatThrownBy(() -> aborted.commit(NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> prepared.abort(NOW.minusSeconds(1))).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> prepared.commit(NOW.minusSeconds(1))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("生成と直接復元のどちらでも必須属性を検証する")
    void validatesRequiredAttributes() {
        // Given
        UUID missingId = null;
        PointAccountClosureState missingState = null;
        Instant missingTime = null;

        // When
        Throwable missingRequest = Assertions.catchThrowable(() -> PointAccountClosure.prepare(missingId, MEMBER_ID, NOW));
        Throwable missingMember = Assertions.catchThrowable(() ->
                new PointAccountClosure(REQUEST_ID, missingId, PointAccountClosureState.COMMITTED, NOW));
        Throwable missingStatus = Assertions.catchThrowable(() ->
                new PointAccountClosure(REQUEST_ID, MEMBER_ID, missingState, NOW));
        Throwable missingUpdatedAt = Assertions.catchThrowable(() -> PointAccountClosure.prepare(REQUEST_ID, MEMBER_ID, missingTime));

        // Then
        Assertions.assertThat(missingRequest).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(missingMember).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(missingStatus).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(missingUpdatedAt).isInstanceOf(ConstraintViolationException.class);
    }
}
