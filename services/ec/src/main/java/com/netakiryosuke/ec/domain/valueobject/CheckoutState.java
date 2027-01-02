package com.netakiryosuke.ec.domain.valueobject;

public enum CheckoutState {
    REQUESTING, OPEN, PROCESSING, FINALIZING, COMPLETED, EXPIRED, CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == EXPIRED || this == CANCELLED;
    }
}
