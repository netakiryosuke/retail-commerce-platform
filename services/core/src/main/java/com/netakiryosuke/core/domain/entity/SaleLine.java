package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.valueobject.SalesNumbers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record SaleLine(
        @NotNull
        UUID id,
        @NotNull
        UUID sourceLineId,
        @NotNull
        SaleLineType lineType,
        @Valid
        ProductSnapshot product,
        @Positive
        @Max(SalesNumbers.MAX)
        long quantity,
        @NotNull
        @Valid
        LedgerAmounts amounts,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long usedPoints,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long earnedPoints,
        @PositiveOrZero
        @Max(10000)
        int taxRateBasisPoints,
        @Valid
        CostSnapshot cost) {

    public SaleLine(UUID id, UUID sourceLineId, SaleLineType lineType, ProductSnapshot product, long quantity,
            LedgerAmounts amounts, long usedPoints, long earnedPoints, int taxRateBasisPoints, CostSnapshot cost) {
        this.id = id;
        this.sourceLineId = sourceLineId;
        this.lineType = lineType;
        this.product = product;
        this.quantity = quantity;
        this.amounts = amounts;
        this.usedPoints = usedPoints;
        this.earnedPoints = earnedPoints;
        this.taxRateBasisPoints = taxRateBasisPoints;
        this.cost = cost;
        DomainValidator.validate(this);
        if (!amounts.isNonnegative() || amounts.discountAmount() != usedPoints
                || (taxRateBasisPoints == 0 && amounts.taxAmount() != 0)) {
            throw new IllegalArgumentException("Invalid sale line amounts");
        }
        if (lineType == SaleLineType.PRODUCT && (product == null || cost == null)
                || lineType == SaleLineType.SHIPPING && (product != null || cost != null || quantity != 1
                    || usedPoints != 0 || earnedPoints != 0)) {
            throw new IllegalArgumentException("Invalid sale line classification");
        }
        if (cost != null) {
            cost.costFor(quantity);
        }
    }

    public long costAmount() {
        return cost == null ? 0 : cost.costFor(quantity);
    }

    @Override
    public String toString() {
        return "SaleLine[redacted]";
    }
}
