package com.netakiryosuke.member.configuration;

import com.netakiryosuke.member.security.MemberEligibilityAuthenticator;
import java.time.Clock;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("member.security.eligibility")
public record MemberEligibilitySecurityProperties(boolean enabled, String issuer,
        String ecClientId, String ecSubject, String pointClientId, String pointSubject) {
    public MemberEligibilityAuthenticator authenticator(Clock clock) {
        return new MemberEligibilityAuthenticator(enabled, issuer, ecClientId, ecSubject,
                pointClientId, pointSubject, clock);
    }

    @Override
    public String toString() {
        return "MemberEligibilitySecurityProperties[enabled=" + enabled + "]";
    }

}
