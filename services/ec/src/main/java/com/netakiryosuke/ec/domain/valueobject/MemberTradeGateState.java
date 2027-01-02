package com.netakiryosuke.ec.domain.valueobject;

public enum MemberTradeGateState {
    ACTIVE,
    PREPARED,
    CLOSED;

    public static MemberTradeGateState from(String value) {
        return switch (value) {
            case "ACTIVE" -> ACTIVE;
            case "PREPARED" -> PREPARED;
            case "CLOSED" -> CLOSED;
            case null, default -> throw new IllegalStateException("Invalid member trade gate state");
        };
    }
}
