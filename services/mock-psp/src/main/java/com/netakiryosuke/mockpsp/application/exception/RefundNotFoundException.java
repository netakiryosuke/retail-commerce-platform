package com.netakiryosuke.mockpsp.application.exception;

public final class RefundNotFoundException extends RuntimeException {
    public RefundNotFoundException() {
        super("Refund not found");
    }
}
