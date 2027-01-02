package com.netakiryosuke.core.domain.event;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record ShipmentEventLine(
        @NotNull
        UUID lineId,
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
        int taxRateBasisPoints) {

    public ShipmentEventLine(UUID lineId, SaleLineType lineType, ProductSnapshot product, long quantity,
            LedgerAmounts amounts, long usedPoints, long earnedPoints, int taxRateBasisPoints) {
        this.lineId = lineId;
        this.lineType = lineType;
        this.product = product;
        this.quantity = quantity;
        this.amounts = amounts;
        this.usedPoints = usedPoints;
        this.earnedPoints = earnedPoints;
        this.taxRateBasisPoints = taxRateBasisPoints;
        DomainValidator.validate(this);
        if (!amounts.isNonnegative() || amounts.discountAmount() != usedPoints
                || (taxRateBasisPoints == 0 && amounts.taxAmount() != 0)) {
            throw new IllegalArgumentException("Invalid shipment event line amounts");
        }
        if ((lineType == SaleLineType.PRODUCT && product == null)
                || (lineType == SaleLineType.SHIPPING && (product != null || quantity != 1
                    || usedPoints != 0 || earnedPoints != 0))) {
            throw new IllegalArgumentException("Invalid shipment event line classification");
        }
    }

    @Override
    public String toString() {
        return "ShipmentEventLine[redacted]";
    }
}
