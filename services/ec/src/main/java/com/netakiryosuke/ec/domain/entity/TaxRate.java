package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.SalesForm;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record TaxRate(
        @NotNull
        UUID id,
        @NotNull
        UUID taxClassificationId,
        @NotNull
        SalesForm salesForm,
        @PositiveOrZero
        @Max(10000)
        int rateBps,
        @NotNull
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        @PositiveOrZero
        long version,
        @NotNull
        Instant updatedAt
) {
    public TaxRate(UUID id, UUID taxClassificationId, SalesForm salesForm, int rateBps,
            LocalDate effectiveFrom, LocalDate effectiveTo, long version, Instant updatedAt) {
        this.id = id;
        this.taxClassificationId = taxClassificationId;
        this.salesForm = salesForm;
        this.rateBps = rateBps;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.version = version;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
        if (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("Invalid tax rate period");
        }
    }

    public boolean isEffectiveOn(LocalDate businessDate) {
        return !businessDate.isBefore(effectiveFrom)
                && (effectiveTo == null || businessDate.isBefore(effectiveTo));
    }

}
