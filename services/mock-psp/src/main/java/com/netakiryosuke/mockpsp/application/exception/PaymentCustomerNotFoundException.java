package com.netakiryosuke.mockpsp.application.exception;

public final class PaymentCustomerNotFoundException extends RuntimeException {
    public PaymentCustomerNotFoundException() {
        super("Payment customer not found");
    }
}
