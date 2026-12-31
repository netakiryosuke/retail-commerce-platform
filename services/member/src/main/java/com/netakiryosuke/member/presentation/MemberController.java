package com.netakiryosuke.member.presentation;

import com.netakiryosuke.member.application.service.MemberApplicationService;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/members")
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
public class MemberController {
    private static final Pattern CANONICAL_UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final MemberApplicationService memberApplicationService;

    public MemberController(MemberApplicationService memberApplicationService) {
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
                    "PROVISIONAL", provisional.version(), false, null, ConsentResponse.from(provisional.registrationConsent()), verifiedEmail);
            case Member.Full full -> new MemberResponse(full.id(), full.code(), "FULL", full.version(),
                    false, ProfileResponse.from(full.profile()), ConsentResponse.from(full.registrationConsent()), verifiedEmail);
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
        ProfileResponse profile,
        ConsentResponse consent,
        String verifiedEmail
    ) {
        @Override
        public String toString() {
            return "MemberResponse[redacted]";
        }
    }

    public record ProfileResponse(
        String name,
        String kana,
        LocalDate birthDate,
        String phone,
        String address,
        String gender
    ) {
        static ProfileResponse from(Profile profile) {
            return new ProfileResponse(profile.name(), profile.kana(), profile.birthDate(), profile.phone(),
                    profile.address(), profile.gender());
        }

        @Override
        public String toString() {
            return "ProfileResponse[redacted]";
        }
    }

    public record ConsentResponse(
        String termsVersion,
        Instant acceptedAt,
        boolean newsletter,
        boolean directMail
    ) {
        static ConsentResponse from(Consent consent) {
            return new ConsentResponse(consent.termsVersion(), consent.acceptedAt(), consent.newsletter(),
                    consent.directMail());
        }

        @Override
        public String toString() {
            return "ConsentResponse[redacted]";
        }
    }

    static class InvalidMemberIdException extends RuntimeException {
    }
}
