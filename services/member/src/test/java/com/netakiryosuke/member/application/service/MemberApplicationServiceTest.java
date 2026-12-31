package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class MemberApplicationServiceTest {
    private final UUID memberId = UUID.randomUUID();
    private final CustomerMemberLookup customerMemberLookup = Mockito.mock(CustomerMemberLookup.class);
    private final MemberApplicationService service = new MemberApplicationService(customerMemberLookup);

    @Test
    @DisplayName("本人会員照会と確認済みメール照会は同じリクエスト内の本人照会に委譲する")
    void lookupUsesScopedCustomerMemberLookup() {
        // Given
        Member member = new Member.Provisional(memberId, UUID.randomUUID(), 0, new Consent("2026-12", Instant.EPOCH));
        VerifiedEmail email = new VerifiedEmail("fixture@example.test");
        Mockito.when(customerMemberLookup.lookup(memberId)).thenReturn(member);
        Mockito.when(customerMemberLookup.lookupVerifiedEmail(memberId)).thenReturn(email);
        // When
        Member result = service.lookup(memberId);
        Optional<VerifiedEmail> verifiedEmail = service.lookupVerifiedEmail(memberId);
        // Then
        Assertions.assertThat(result).isEqualTo(member);
        Assertions.assertThat(verifiedEmail).contains(email);
        Mockito.verify(customerMemberLookup).lookup(memberId);
        Mockito.verify(customerMemberLookup).lookupVerifiedEmail(memberId);
    }
}
