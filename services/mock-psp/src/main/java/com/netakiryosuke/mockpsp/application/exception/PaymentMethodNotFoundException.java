package com.netakiryosuke.mockpsp.application.exception;

public final class PaymentMethodNotFoundException extends RuntimeException {
    public PaymentMethodNotFoundException() {
        super("Payment method not found");
    }
}
