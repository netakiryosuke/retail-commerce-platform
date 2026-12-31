package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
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

    public boolean overlaps(TaxRate other) {
        return taxClassificationId.equals(other.taxClassificationId())
                && salesForm == other.salesForm()
                && (effectiveTo == null || other.effectiveFrom().isBefore(effectiveTo))
                && (other.effectiveTo() == null || effectiveFrom.isBefore(other.effectiveTo()));
    }

    public TaxRate updateFuture(int rateBps, LocalDate effectiveFrom, LocalDate effectiveTo,
            LocalDate businessDate, Instant now) {
        Objects.requireNonNull(businessDate);
        if (!this.effectiveFrom.isAfter(businessDate)
                || effectiveFrom == null || !effectiveFrom.isAfter(businessDate)) {
            throw new IllegalStateException("Only a future tax rate version may change");
        }
        return new TaxRate(id, taxClassificationId, salesForm, rateBps,
                effectiveFrom, effectiveTo, Math.incrementExact(version), now);
    }

    public TaxRate closeForSuccessor(LocalDate successorFrom, LocalDate businessDate, Instant now) {
        Objects.requireNonNull(businessDate);
        Objects.requireNonNull(successorFrom);
        if (effectiveTo != null || !successorFrom.isAfter(effectiveFrom)
                || !successorFrom.isAfter(businessDate)) {
            throw new IllegalStateException("Only an open tax rate version may be closed prospectively");
        }
        return new TaxRate(id, taxClassificationId, salesForm, rateBps,
                effectiveFrom, successorFrom, Math.incrementExact(version), now);
    }
}
