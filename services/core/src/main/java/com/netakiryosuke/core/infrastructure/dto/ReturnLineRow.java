package com.netakiryosuke.core.infrastructure.dto;

import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.util.UUID;

public record ReturnLineRow(
        UUID id,
        UUID saleLineId,
        UUID originalLineId,
        String lineType,
        long signedQuantity,
        long resellableQuantity,
        long signedGrossAmount,
        long signedDiscountAmount,
        long signedNetAmount,
        long signedTaxAmount,
        long signedChargeAmount,
        long signedCostAmount,
        long usedPointsReturned,
        long earnedPointsRevoked,
        int taxRateBasisPoints,
        long returnLoss) {

    public ReturnLine toDomain() {
        return new ReturnLine(id, saleLineId, originalLineId, SaleLineType.valueOf(lineType),
                signedQuantity, resellableQuantity,
                new LedgerAmounts(signedGrossAmount, signedDiscountAmount, signedNetAmount,
                        signedTaxAmount, signedChargeAmount),
                signedCostAmount, usedPointsReturned, earnedPointsRevoked, taxRateBasisPoints, returnLoss);
    }

    @Override
    public String toString() {
        return "ReturnLineRow[redacted]";
    }
}
