package com.netakiryosuke.member.application.port.contract;

public record VerifiedIdentity(String issuer, String subject) {
    public VerifiedIdentity {
        if (issuer.isBlank() || subject.isBlank()) {
            throw new IllegalArgumentException("認証主体が必要です");
        }
    }

    @Override
    public String toString() {
        return "VerifiedIdentity[redacted]";
    }
}
