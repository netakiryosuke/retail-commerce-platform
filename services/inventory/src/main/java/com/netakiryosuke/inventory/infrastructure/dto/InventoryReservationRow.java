package com.netakiryosuke.inventory.infrastructure.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record InventoryReservationRow(
        UUID id,
        UUID checkoutId,
        UUID orderId,
        String state,
        OffsetDateTime createdAt,
        OffsetDateTime expiresAt,
        Long version,
        String releaseReason,
        UUID skuId,
        Long quantity
) {
}
