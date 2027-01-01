package com.netakiryosuke.mockpsp.application.service;

class CaptureNotFoundException extends RuntimeException {
    CaptureNotFoundException() {
        super("Capture not found");
    }
}
