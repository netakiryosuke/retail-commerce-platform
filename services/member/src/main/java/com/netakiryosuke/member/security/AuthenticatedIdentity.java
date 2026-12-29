package com.netakiryosuke.member.security;

/** 認証済み主体を表す。トークンの検証そのものは行わない。 */
public record AuthenticatedIdentity(String issuer, String subject) {
    public AuthenticatedIdentity {
        if (issuer.isBlank() || subject.isBlank()) {
            throw new IllegalArgumentException("認証主体が必要です");
        }
    }

    @Override
    public String toString() {
        return "AuthenticatedIdentity[redacted]";
    }
}
