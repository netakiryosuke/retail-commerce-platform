package com.netakiryosuke.mockpsp.application.exception;

public final class CaptureNotFoundException extends RuntimeException {
    public CaptureNotFoundException() {
        super("Capture not found");
    }
}
