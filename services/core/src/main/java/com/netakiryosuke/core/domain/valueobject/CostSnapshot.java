package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record CostSnapshot(
        @NotNull
        UUID costVersionId,
        @PositiveOrZero
        long costVersion,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long unitCost) {

    public CostSnapshot(UUID costVersionId, long costVersion, long unitCost) {
        this.costVersionId = costVersionId;
        this.costVersion = costVersion;
        this.unitCost = unitCost;
        DomainValidator.validate(this);
    }

    public long costFor(long quantity) {
        return SalesNumbers.multiply(unitCost, quantity);
    }

    @Override
    public String toString() {
        return "CostSnapshot[redacted]";
    }
}
