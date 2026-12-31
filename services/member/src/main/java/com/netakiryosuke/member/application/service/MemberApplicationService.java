package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
public class MemberApplicationService {
    private final CustomerMemberLookup customerMemberLookup;

    MemberApplicationService(CustomerMemberLookup customerMemberLookup) {
        this.customerMemberLookup = customerMemberLookup;
    }

    @PreAuthorize("hasAuthority('SCOPE_member.read')")
    public Member lookup(UUID memberId) {
        return customerMemberLookup.lookup(memberId);
    }

    @PreAuthorize("hasAuthority('SCOPE_member.read')")
    public Optional<VerifiedEmail> lookupVerifiedEmail(UUID memberId) {
        return Optional.of(customerMemberLookup.lookupVerifiedEmail(memberId));
    }
}
