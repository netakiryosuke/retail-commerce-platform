package com.netakiryosuke.member.application.service;

public class MemberVersionConflictException extends RuntimeException {
    public MemberVersionConflictException() {
        super("会員の版が一致しません");
    }
}
