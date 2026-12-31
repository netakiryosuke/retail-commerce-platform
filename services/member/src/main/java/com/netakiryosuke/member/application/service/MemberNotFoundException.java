package com.netakiryosuke.member.application.service;

public class MemberNotFoundException extends RuntimeException {
    public MemberNotFoundException() {
        super("会員を取得できません");
    }
}
