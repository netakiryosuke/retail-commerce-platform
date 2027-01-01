package com.netakiryosuke.mockpsp.infrastructure.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record RefundRow(
    UUID id,
    UUID captureId,
    String merchantId,
    UUID merchantRefundReference,
    long amount,
    String currency,
    String state,
    String finalOutcome,
    OffsetDateTime effectiveAt,
    String failureCode
) {
    @Override
    public String toString() {
        return "RefundRow[redacted]";
    }
}
