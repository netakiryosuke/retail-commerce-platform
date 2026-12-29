package com.netakiryosuke.member.domain.exception;

public final class MemberCodeConflict extends RuntimeException {
    public MemberCodeConflict() {
        super("会員コードが重複しています");
    }
}
