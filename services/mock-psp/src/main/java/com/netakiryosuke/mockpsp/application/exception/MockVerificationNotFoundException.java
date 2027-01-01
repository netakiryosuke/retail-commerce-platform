package com.netakiryosuke.mockpsp.application.exception;

public final class MockVerificationNotFoundException extends RuntimeException {
    public MockVerificationNotFoundException() {
        super("Mock verification not found");
    }
}
