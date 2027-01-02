package com.netakiryosuke.member.presentation;

import com.netakiryosuke.member.application.service.MemberApplicationService;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/members")
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
public class MemberRestController {
    private static final Pattern CANONICAL_UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final MemberApplicationService memberApplicationService;

    public MemberRestController(MemberApplicationService memberApplicationService) {
        this.memberApplicationService = memberApplicationService;
    }

    @GetMapping("/{memberid}")
    public ResponseEntity<MemberResponse> get(@PathVariable("memberid") String memberId) {
        if (!CANONICAL_UUID.matcher(memberId).matches()) {
            throw new InvalidMemberIdException();
        }
        UUID canonicalId = UUID.fromString(memberId);
        Member member = memberApplicationService.lookup(canonicalId);
        String verifiedEmail = memberApplicationService.lookupVerifiedEmail(canonicalId).map(VerifiedEmail::value).orElse(null);
        MemberResponse response = switch (member) {
            case Member.Provisional provisional -> new MemberResponse(provisional.id(), provisional.code(),
                    "PROVISIONAL", provisional.version(), false, null, provisional.registrationConsent(), verifiedEmail);
            case Member.Full full -> new MemberResponse(full.id(), full.code(), "FULL", full.version(),
                    false, full.profile(), full.registrationConsent(), verifiedEmail);
            case Member.Withdrawn withdrawn -> throw new AccessDeniedException("退会済みの会員は利用できません");
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .eTag("\"" + member.version() + "\"")
                .body(response);
    }

    public record MemberResponse(
        UUID memberId,
        UUID memberCode,
        String status,
        long version,
        boolean withdrawalPending,
        Profile profile,
        Consent consent,
        String verifiedEmail
    ) {
        @Override
        public String toString() {
            return "MemberResponse[redacted]";
        }
    }

    static class InvalidMemberIdException extends RuntimeException {
    }
}
