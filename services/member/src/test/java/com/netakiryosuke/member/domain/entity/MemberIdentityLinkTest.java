package com.netakiryosuke.member.domain.entity;

import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberIdentityLinkTest {
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("発行者と主体の組を独立した会員IDに結びつける")
    void identity() {
        // Given
        MemberIdentityLink link = new MemberIdentityLink("issuer", "subject", memberId);
        // When
        // Then
        Assertions.assertThat(link.issuer()).isEqualTo("issuer");
        Assertions.assertThat(link.subject()).isEqualTo("subject");
        Assertions.assertThat(link.memberId()).isEqualTo(memberId);
        Assertions.assertThat(link).isNotEqualTo(new MemberIdentityLink("other", "subject", memberId));
    }

    @Test
    @DisplayName("発行者・主体・会員IDの欠損を拒否する")
    void invalid() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new MemberIdentityLink("", "subject", memberId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new MemberIdentityLink("issuer", " ", memberId));
        Assertions.assertThatNullPointerException().isThrownBy(() -> new MemberIdentityLink(null, "subject", memberId));
        Assertions.assertThatNullPointerException().isThrownBy(() -> new MemberIdentityLink("issuer", null, memberId));
        Assertions.assertThatNullPointerException().isThrownBy(() -> new MemberIdentityLink("issuer", "subject", null));
    }

    @Test
    @DisplayName("文字列表現に発行者・主体・会員IDを含めない")
    void redacted() {
        // Given
        MemberIdentityLink link = new MemberIdentityLink("issuer", "subject", memberId);
        // When
        String representation = link.toString();
        // Then
        Assertions.assertThat(representation).isEqualTo("MemberIdentityLink[redacted]");
    }
}
