package com.netakiryosuke.productmaster.infrastructure.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record SkuCostSearchRow(long totalElements, UUID id, UUID skuId, Long unitCostYen,
                               OffsetDateTime effectiveFrom, OffsetDateTime effectiveTo,
                               Long version, OffsetDateTime updatedAt) {
    @Override
    public String toString() {
        return "SkuCostSearchRow[redacted]";
    }
}
