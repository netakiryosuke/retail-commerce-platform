package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberEligibilityTest {
    private final UUID memberId = UUID.randomUUID();
    private final Member provisional = new Member.Provisional(memberId, UUID.randomUUID(), 2,
            new Consent("2026-12", Instant.EPOCH));

    @Test
    @DisplayName("仮会員と本会員の資格および会員版を区別する")
    void activeMember() {
        // Given
        Member full = provisional.promote(2, new Profile("氏名", "シメイ", LocalDate.of(2000, 1, 1),
                "09012345678", "東京都", null));
        // When
        MemberEligibility provisionalEligibility = MemberEligibility.evaluate(provisional, false, true);
        MemberEligibility fullEligibility = MemberEligibility.evaluate(full, false, true);
        // Then
        Assertions.assertThat(provisionalEligibility).isEqualTo(new MemberEligibility(memberId, true, true, false, 2));
        Assertions.assertThat(fullEligibility).isEqualTo(new MemberEligibility(memberId, true, true, true, 3));
    }

    @Test
    @DisplayName("退会調整中または主体無効時は全資格を拒否する")
    void blockedMember() {
        // Given
        // When
        MemberEligibility pending = MemberEligibility.evaluate(provisional, true, true);
        MemberEligibility invalid = MemberEligibility.evaluate(provisional, false, false);
        // Then
        Assertions.assertThat(pending).isEqualTo(MemberEligibility.denied(memberId, 2));
        Assertions.assertThat(invalid).isEqualTo(MemberEligibility.denied(memberId, 2));
    }

    @Test
    @DisplayName("本会員でも退会調整中や主体無効なら利用を含めた全資格を拒否する")
    void blockedFullMember() {
        // Given
        Member full = provisional.promote(2, new Profile("氏名", "シメイ", LocalDate.of(2000, 1, 1),
                "09012345678", "東京都", null));
        // When
        MemberEligibility pending = MemberEligibility.evaluate(full, true, true);
        MemberEligibility invalid = MemberEligibility.evaluate(full, false, false);
        MemberEligibility both = MemberEligibility.evaluate(full, true, false);
        // Then
        Assertions.assertThat(pending).isEqualTo(MemberEligibility.denied(memberId, 3));
        Assertions.assertThat(invalid).isEqualTo(MemberEligibility.denied(memberId, 3));
        Assertions.assertThat(both).isEqualTo(MemberEligibility.denied(memberId, 3));
    }

    @Test
    @DisplayName("全資格拒否結果は元の会員IDと会員版を保持する")
    void deniedPreservesIdentityAndVersion() {
        // Given
        long withdrawnVersion = 4;
        // When
        MemberEligibility denied = MemberEligibility.denied(memberId, withdrawnVersion);
        // Then
        Assertions.assertThat(denied.memberId()).isEqualTo(memberId);
        Assertions.assertThat(denied.memberVersion()).isEqualTo(withdrawnVersion);
        Assertions.assertThat(denied.purchaseAllowed()).isFalse();
        Assertions.assertThat(denied.pointEarnAllowed()).isFalse();
        Assertions.assertThat(denied.pointRedeemAllowed()).isFalse();
    }

    @Test
    @DisplayName("識別子・版・資格の組合せが不正なDomainを生成できない")
    void invalidEligibility() {
        // Given
        // When
        Throwable negative = Assertions.catchThrowable(() -> MemberEligibility.denied(memberId, -1));
        Throwable missing = Assertions.catchThrowable(() -> MemberEligibility.denied(null, 0));
        Throwable invalid = Assertions.catchThrowable(() -> new MemberEligibility(memberId, false, true, true, 0));
        // Then
        Assertions.assertThat(negative).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(missing).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(invalid).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("退会済み会員は主体が有効とされても全資格を拒否する")
    void withdrawnAlwaysDenied() {
        // Given
        Member.Withdrawn withdrawn = provisional.withdraw(2, Instant.EPOCH);

        // When
        MemberEligibility eligibility = MemberEligibility.evaluate(withdrawn, false, true);

        // Then
        Assertions.assertThat(eligibility).isEqualTo(MemberEligibility.denied(memberId, 3));
        Assertions.assertThat(MemberEligibility.evaluate(withdrawn, true, true)).isEqualTo(eligibility);
        Assertions.assertThat(MemberEligibility.evaluate(withdrawn, false, false)).isEqualTo(eligibility);
    }

}
