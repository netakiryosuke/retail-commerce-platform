package com.netakiryosuke.member.application.port.contract;

// 呼出側で顧客 Realm・主体の有効性・メール確認を検証済みであること。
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
