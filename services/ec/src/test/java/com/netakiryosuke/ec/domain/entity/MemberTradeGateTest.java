package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.MemberTradeGateState;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberTradeGateTest {
    private final UUID memberId = UUID.randomUUID();
    private final UUID closureId = UUID.randomUUID();

    @Test
    @DisplayName("退会準備中と閉鎖済みの受付行は新規購入を阻止する")
    void blocksNewPurchaseByState() {
        // Given
        MemberTradeGate active = new MemberTradeGate(memberId, MemberTradeGateState.ACTIVE, null, 0);
        MemberTradeGate prepared = new MemberTradeGate(memberId, MemberTradeGateState.PREPARED, closureId, 1);
        MemberTradeGate closed = new MemberTradeGate(memberId, MemberTradeGateState.CLOSED, closureId, 2);

        // When・Then
        Assertions.assertThat(active.blocksNewPurchase()).isFalse();
        Assertions.assertThat(prepared.blocksNewPurchase()).isTrue();
        Assertions.assertThat(closed.blocksNewPurchase()).isTrue();
    }

    @Test
    @DisplayName("永続化済みの会員ID・状態・閉鎖ID・版を保持する")
    void retainsPersistedFields() {
        // Given
        long version = 9_007_199_254_740_991L;

        // When
        MemberTradeGate gate = new MemberTradeGate(memberId, MemberTradeGateState.PREPARED, closureId, version);

        // Then
        Assertions.assertThat(gate.memberId()).isEqualTo(memberId);
        Assertions.assertThat(gate.state()).isEqualTo(MemberTradeGateState.PREPARED);
        Assertions.assertThat(gate.activeClosureId()).isEqualTo(closureId);
        Assertions.assertThat(gate.version()).isEqualTo(version);
        Assertions.assertThat(gate.toString()).doesNotContain(memberId.toString(), closureId.toString());
    }

    @Test
    @DisplayName("会員ID・状態の欠落と版の範囲外を拒否する")
    void rejectsInvalidFields() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new MemberTradeGate(null, MemberTradeGateState.ACTIVE, null, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new MemberTradeGate(memberId, null, null, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new MemberTradeGate(memberId, MemberTradeGateState.ACTIVE, null, -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new MemberTradeGate(memberId, MemberTradeGateState.ACTIVE, null, 9_007_199_254_740_992L));
    }
}
