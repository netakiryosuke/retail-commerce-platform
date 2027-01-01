package com.netakiryosuke.core.infrastructure.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record ReturnDocumentRow(
        UUID id,
        UUID saleDocumentId,
        UUID orderId,
        UUID originalShipmentId,
        UUID sourceReturnId,
        UUID eventId,
        LocalDate businessDate,
        OffsetDateTime occurredAt,
        OffsetDateTime postedAt,
        long grossAmount,
        long discountAmount,
        long netAmount,
        long taxAmount,
        long cardAmount,
        List<ReturnLineRow> lines) {

    @Override
    public String toString() {
        return "ReturnDocumentRow[redacted]";
    }
}
