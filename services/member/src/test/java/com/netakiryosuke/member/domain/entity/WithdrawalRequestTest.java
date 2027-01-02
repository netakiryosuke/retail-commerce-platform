package com.netakiryosuke.member.domain.entity;

import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WithdrawalRequestTest {
    private static final Instant NOW = Instant.parse("2027-01-03T00:00:00.123456Z");
    private static final Instant LATER = NOW.plusSeconds(1);
    private final UUID requestId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("本人退会依頼は準備中から開始し会員版照合後に確定して識別子と作成時刻を維持する")
    void commitsPreparedRequest() {
        // Given
        WithdrawalRequest preparing = selfRequest();

        // When
        WithdrawalRequest committed = preparing.commit(3, LATER);

        // Then
        Assertions.assertThat(preparing.status()).isEqualTo(WithdrawalRequest.Status.PREPARING);
        Assertions.assertThat(preparing.version()).isZero();
        Assertions.assertThat(preparing.decidedAt()).isNull();
        Assertions.assertThat(preparing.isPending()).isTrue();
        Assertions.assertThat(committed.status()).isEqualTo(WithdrawalRequest.Status.COMMITTED);
        Assertions.assertThat(committed.id()).isEqualTo(requestId);
        Assertions.assertThat(committed.memberId()).isEqualTo(memberId);
        Assertions.assertThat(committed.requesterType()).isEqualTo(WithdrawalRequest.RequesterType.SELF);
        Assertions.assertThat(committed.version()).isEqualTo(1);
        Assertions.assertThat(committed.expectedMemberVersion()).isEqualTo(3);
        Assertions.assertThat(committed.createdAt()).isEqualTo(NOW);
        Assertions.assertThat(committed.decidedAt()).isEqualTo(LATER);
        Assertions.assertThat(committed.isPending()).isFalse();
    }

    @Test
    @DisplayName("中止中は未確定のまま保持し退会成立に戻れず必要な中止確認後だけ最終却下とする")
    void abortsWithoutAllowingCommit() {
        // Given
        WithdrawalRequest preparing = selfRequest();

        // When
        WithdrawalRequest aborting = preparing.beginAbort();
        WithdrawalRequest rejected = aborting.reject(LATER);

        // Then
        Assertions.assertThat(aborting.status()).isEqualTo(WithdrawalRequest.Status.ABORTING);
        Assertions.assertThat(aborting.isPending()).isTrue();
        Assertions.assertThat(aborting.decidedAt()).isNull();
        Assertions.assertThat(aborting.version()).isEqualTo(1);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> aborting.commit(3, LATER));
        Assertions.assertThatIllegalStateException().isThrownBy(aborting::beginAbort);
        Assertions.assertThat(rejected.status()).isEqualTo(WithdrawalRequest.Status.REJECTED);
        Assertions.assertThat(rejected.version()).isEqualTo(2);
        Assertions.assertThat(rejected.decidedAt()).isEqualTo(LATER);
        Assertions.assertThat(rejected.isPending()).isFalse();
    }

    @Test
    @DisplayName("会員版不一致と確定結果の上書きを拒否する")
    void rejectsStaleVersionAndTerminalChanges() {
        // Given
        WithdrawalRequest preparing = selfRequest();
        WithdrawalRequest committed = preparing.commit(3, LATER);
        WithdrawalRequest rejected = preparing.reject(LATER);

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> preparing.commit(4, LATER));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> committed.commit(3, LATER));
        Assertions.assertThatIllegalStateException().isThrownBy(committed::beginAbort);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> committed.reject(LATER));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> rejected.commit(3, LATER));
        Assertions.assertThatIllegalStateException().isThrownBy(rejected::beginAbort);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> rejected.reject(LATER));
    }

    @Test
    @DisplayName("代理退会の案件参照と理由区分は必須で状態遷移でも担当者参照を保持する")
    void validatesDelegatedRequest() {
        // Given
        WithdrawalRequest delegated = WithdrawalRequest.prepare(requestId, memberId,
                WithdrawalRequest.RequesterType.DELEGATED, "fixture-staff", "fixture-case", "VERIFIED_CASE", 3, NOW);

        // When
        WithdrawalRequest committed = delegated.commit(3, LATER);

        // Then
        Assertions.assertThat(committed.actorRef()).isEqualTo(delegated.actorRef());
        Assertions.assertThat(committed.caseRef()).isEqualTo(delegated.caseRef());
        Assertions.assertThat(committed.reasonCode()).isEqualTo(delegated.reasonCode());
        Assertions.assertThat(committed.requesterType()).isEqualTo(WithdrawalRequest.RequesterType.DELEGATED);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.DELEGATED, "staff", null, "VERIFIED_CASE", 3, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.DELEGATED, "staff", "case", " ", 3, NOW));
    }

    @Test
    @DisplayName("復元時も依頼状態と確定日時の関係・版・識別子・時刻精度を検証する")
    void rejectsInvalidRestoredState() {
        // Given
        WithdrawalRequest preparing = selfRequest();

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> preparing.commit(3, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> preparing.reject(NOW.minusSeconds(1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> preparing.commit(3, NOW.plusNanos(1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new WithdrawalRequest(requestId, memberId,
                WithdrawalRequest.Status.ABORTING, WithdrawalRequest.RequesterType.SELF, "actor",
                null, null, 1, 3, NOW, LATER));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new WithdrawalRequest(requestId, memberId,
                WithdrawalRequest.Status.REJECTED, WithdrawalRequest.RequesterType.SELF, "actor",
                null, null, 1, 3, NOW, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new WithdrawalRequest(requestId, memberId,
                WithdrawalRequest.Status.PREPARING, WithdrawalRequest.RequesterType.SELF, "actor",
                null, null, -1, 3, NOW, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(null,
                memberId, WithdrawalRequest.RequesterType.SELF, "actor", null, null, 3, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.SELF, "actor", null, null, -1, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.SELF, "actor", null, null, 3, NOW.plusNanos(1)));
    }

    @Test
    @DisplayName("監査用参照は文字数と文字の制約を守り文字列表現に露出しない")
    void validatesAndRedactsReferences() {
        // Given
        WithdrawalRequest request = WithdrawalRequest.prepare(requestId, memberId,
                WithdrawalRequest.RequesterType.DELEGATED, "𠮷".repeat(255), "案件".repeat(50),
                "R".repeat(64), 3, NOW);

        // When
        String rendered = request.toString();

        // Then
        Assertions.assertThat(rendered).doesNotContain(request.actorRef(), request.caseRef(),
                request.reasonCode(), requestId.toString(), memberId.toString());
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.SELF, "𠮷".repeat(256), null, null, 3, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.DELEGATED, "actor", "案".repeat(101), "REASON", 3, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.DELEGATED, "actor", "case", "R".repeat(65), 3, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> WithdrawalRequest.prepare(requestId,
                memberId, WithdrawalRequest.RequesterType.SELF, String.valueOf((char) 0), null, null, 3, NOW));
    }

    private WithdrawalRequest selfRequest() {
        return WithdrawalRequest.prepare(requestId, memberId, WithdrawalRequest.RequesterType.SELF,
                "fixture-customer", null, null, 3, NOW);
    }
}
