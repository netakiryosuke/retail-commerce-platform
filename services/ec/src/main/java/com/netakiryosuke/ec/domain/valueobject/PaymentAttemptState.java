package com.netakiryosuke.ec.domain.valueobject;

public enum PaymentAttemptState {
    AUTHORIZE_PENDING,
    UNKNOWN,
    AUTHORIZED,
    FINALIZING,
    ACCEPTED,
    VOID_PENDING,
    VOIDED,
    FAILED;

    public boolean isTerminal() {
        return this == ACCEPTED || this == VOIDED || this == FAILED;
    }
}
