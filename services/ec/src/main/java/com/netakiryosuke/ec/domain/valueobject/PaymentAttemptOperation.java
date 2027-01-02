package com.netakiryosuke.ec.domain.valueobject;

public enum PaymentAttemptOperation {
    EXTEND_INVENTORY,
    RESERVE_POINTS,
    AUTHORIZE,
    COMMIT_INVENTORY,
    VOID_AUTHORIZATION,
    RELEASE_POINTS,
    RELEASE_INVENTORY
}
