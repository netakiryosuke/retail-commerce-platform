package com.netakiryosuke.member.security;

public class IdentityUnavailableException extends RuntimeException {
    public IdentityUnavailableException() {
        super("認証基盤の現在状態を確認できません");
    }
}
