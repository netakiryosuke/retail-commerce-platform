package com.netakiryosuke.productmaster.infrastructure.dao;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TaxRateSearchRow(long totalElements, UUID id, UUID taxClassificationId, String salesForm,
                               Integer rateBps, LocalDate effectiveFrom, LocalDate effectiveTo,
                               Long version, OffsetDateTime updatedAt) {
}
