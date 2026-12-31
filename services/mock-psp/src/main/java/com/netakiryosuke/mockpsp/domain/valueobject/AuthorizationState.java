package com.netakiryosuke.mockpsp.domain.valueobject;

public enum AuthorizationState {
    PENDING,
    AUTHORIZED,
    DECLINED,
    EXPIRED,
    VOID_PENDING,
    VOIDED,
    CAPTURE_PENDING,
    CAPTURED
}
