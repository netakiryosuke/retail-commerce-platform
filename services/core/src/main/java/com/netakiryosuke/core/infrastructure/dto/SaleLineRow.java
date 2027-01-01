package com.netakiryosuke.core.infrastructure.dto;

import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.util.UUID;

public record SaleLineRow(
        UUID id,
        UUID sourceLineId,
        String lineType,
        UUID skuId,
        UUID commonCategoryId,
        String categoryName,
        String skuName,
        long quantity,
        long grossAmount,
        long discountAmount,
        long netAmount,
        long taxAmount,
        long chargeAmount,
        long usedPoints,
        long earnedPoints,
        int taxRateBasisPoints,
        long unitCost,
        UUID costVersionId,
        Long costVersion) {

    public SaleLine toDomain() {
        SaleLineType type = SaleLineType.valueOf(lineType);
        ProductSnapshot product = type == SaleLineType.PRODUCT
                ? new ProductSnapshot(skuId, commonCategoryId, skuName, categoryName) : null;
        CostSnapshot cost = type == SaleLineType.PRODUCT
                ? new CostSnapshot(costVersionId, costVersion, unitCost) : null;
        LedgerAmounts amounts = new LedgerAmounts(grossAmount, discountAmount, netAmount, taxAmount, chargeAmount);
        return new SaleLine(id, sourceLineId, type, product, quantity, amounts,
                usedPoints, earnedPoints, taxRateBasisPoints, cost);
    }
}
