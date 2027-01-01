package com.netakiryosuke.inventory.infrastructure.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record InventoryRow(
        UUID skuId,
        Long onHand,
        Long version,
        OffsetDateTime updatedAt
) {
}
