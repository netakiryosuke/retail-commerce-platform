package com.netakiryosuke.member.security;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public final class VerifiedMemberMachineAuthentication extends JwtAuthenticationToken {
    VerifiedMemberMachineAuthentication(JwtAuthenticationToken authentication) {
        super(authentication.getToken(), authentication.getAuthorities(), authentication.getName());
        if (!authentication.isAuthenticated()) {
            throw new IllegalArgumentException("未認証の機械主体です");
        }
    }

    @Override
    public String toString() {
        return "VerifiedMemberMachineAuthentication[redacted]";
    }
}
