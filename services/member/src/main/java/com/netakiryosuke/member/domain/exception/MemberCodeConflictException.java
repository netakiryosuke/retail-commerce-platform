package com.netakiryosuke.member.domain.exception;

public final class MemberCodeConflictException extends RuntimeException {
    public MemberCodeConflictException() {
        super("会員コードが重複しています");
    }
}
