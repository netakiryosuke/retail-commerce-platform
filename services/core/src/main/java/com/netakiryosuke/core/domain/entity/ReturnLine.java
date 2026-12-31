package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.valueobject.SalesNumbers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Negative;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record ReturnLine(
        @NotNull
        UUID id,
        @NotNull
        UUID saleLineId,
        @NotNull
        UUID originalLineId,
        @NotNull
        SaleLineType lineType,
        @Negative
        @Min(-SalesNumbers.MAX)
        long signedQuantity,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long resellableQuantity,
        @NotNull
        @Valid
        LedgerAmounts signedAmounts,
        @Min(-SalesNumbers.MAX)
        @Max(0)
        long signedCostAmount,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long usedPointsReturned,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long earnedPointsRevoked,
        @PositiveOrZero
        @Max(10000)
        int taxRateBasisPoints,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long returnLoss) {

    public ReturnLine(UUID id, UUID saleLineId, UUID originalLineId, SaleLineType lineType, long signedQuantity,
            long resellableQuantity, LedgerAmounts signedAmounts, long signedCostAmount, long usedPointsReturned,
            long earnedPointsRevoked, int taxRateBasisPoints, long returnLoss) {
        this.id = id;
        this.saleLineId = saleLineId;
        this.originalLineId = originalLineId;
        this.lineType = lineType;
        this.signedQuantity = signedQuantity;
        this.resellableQuantity = resellableQuantity;
        this.signedAmounts = signedAmounts;
        this.signedCostAmount = signedCostAmount;
        this.usedPointsReturned = usedPointsReturned;
        this.earnedPointsRevoked = earnedPointsRevoked;
        this.taxRateBasisPoints = taxRateBasisPoints;
        this.returnLoss = returnLoss;
        DomainValidator.validate(this);
        if (!signedAmounts.isNonpositive() || -signedAmounts.discountAmount() != usedPointsReturned
                || resellableQuantity > -signedQuantity || returnLoss > -signedCostAmount
                || (taxRateBasisPoints == 0 && signedAmounts.taxAmount() != 0)) {
            throw new IllegalArgumentException("Invalid return line amounts");
        }
        if (lineType == SaleLineType.SHIPPING && (signedQuantity != -1 || resellableQuantity != 0
                || usedPointsReturned != 0 || earnedPointsRevoked != 0 || signedCostAmount != 0 || returnLoss != 0)) {
            throw new IllegalArgumentException("Invalid shipping return");
        }
    }

    public static ReturnLine reverse(UUID id, SaleLine original, long quantity, long resellableQuantity,
            LedgerAmounts refunded, long usedPointsReturned, long earnedPointsRevoked) {
        if (quantity <= 0 || quantity > original.quantity() || resellableQuantity < 0 || resellableQuantity > quantity
                || !refunded.isNonnegative() || refunded.exceeds(original.amounts())) {
            throw new IllegalArgumentException("Invalid refund allocation");
        }
        long costAmount = original.cost() == null ? 0 : original.cost().costFor(quantity);
        long loss = original.cost() == null ? 0 : original.cost().costFor(quantity - resellableQuantity);
        return new ReturnLine(id, original.id(), original.sourceLineId(), original.lineType(), -quantity,
                resellableQuantity, refunded.reverse(), -costAmount, usedPointsReturned, earnedPointsRevoked,
                original.taxRateBasisPoints(), loss);
    }

    @Override
    public String toString() {
        return "ReturnLine[redacted]";
    }
}
