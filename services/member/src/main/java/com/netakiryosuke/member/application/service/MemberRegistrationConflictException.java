package com.netakiryosuke.member.application.service;

public class MemberRegistrationConflictException extends RuntimeException {
    public MemberRegistrationConflictException() {
        super("現在の会員状態では登録・昇格できません");
    }
}
