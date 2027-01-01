package com.netakiryosuke.productmaster.application.exception;

public final class CsvReadException extends IllegalArgumentException {
    private final Reason reason;

    public CsvReadException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    public enum Reason {
        BYTE_LIMIT_EXCEEDED, ROW_LIMIT_EXCEEDED, INVALID_ENCODING, INVALID_HEADER, INVALID_RECORD, NO_DATA
    }
}
