package com.netakiryosuke.core.infrastructure.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record SaleDocumentRow(
        UUID id,
        UUID orderId,
        UUID sourceShipmentId,
        UUID eventId,
        LocalDate businessDate,
        OffsetDateTime occurredAt,
        OffsetDateTime postedAt,
        long grossAmount,
        long discountAmount,
        long netAmount,
        long taxAmount,
        long cardAmount,
        List<SaleLineRow> lines) {
}
