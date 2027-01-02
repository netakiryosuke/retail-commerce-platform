package com.netakiryosuke.ec.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberTradeGateStateTest {
    @Test
    @DisplayName("定義済みの三状態を復元する")
    void restoresDefinedStates() {
        // Given
        // When・Then
        Assertions.assertThat(MemberTradeGateState.from("ACTIVE")).isEqualTo(MemberTradeGateState.ACTIVE);
        Assertions.assertThat(MemberTradeGateState.from("PREPARED")).isEqualTo(MemberTradeGateState.PREPARED);
        Assertions.assertThat(MemberTradeGateState.from("CLOSED")).isEqualTo(MemberTradeGateState.CLOSED);
    }

    @Test
    @DisplayName("不明・欠落・表記の異なる状態は元の値を露出せず拒否する")
    void rejectsInvalidStates() {
        // Given
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> MemberTradeGateState.from("UNKNOWN"))
                .withMessage("Invalid member trade gate state");
        Assertions.assertThatIllegalStateException().isThrownBy(() -> MemberTradeGateState.from(null))
                .withMessage("Invalid member trade gate state");
        Assertions.assertThatIllegalStateException().isThrownBy(() -> MemberTradeGateState.from("active"))
                .withMessage("Invalid member trade gate state");
        Assertions.assertThatIllegalStateException().isThrownBy(() -> MemberTradeGateState.from(" ACTIVE"))
                .withMessage("Invalid member trade gate state");
    }
}
