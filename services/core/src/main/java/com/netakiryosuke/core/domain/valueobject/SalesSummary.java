package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record SalesSummary(
        @NotNull
        SalesGroup group,
        @Min(0)
        @Max(SalesNumbers.MAX)
        long saleNetAmount,
        @Min(-SalesNumbers.MAX)
        @Max(0)
        long returnNetAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long shippingNetAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long taxAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long cardAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long pointDiscountAmount,
        @Min(0)
        @Max(SalesNumbers.MAX)
        long soldQuantity,
        @Min(-SalesNumbers.MAX)
        @Max(0)
        long returnedQuantity) {

    public SalesSummary(SalesGroup group, long saleNetAmount, long returnNetAmount,
            long shippingNetAmount, long taxAmount, long cardAmount, long pointDiscountAmount,
            long soldQuantity, long returnedQuantity) {
        this.group = group;
        this.saleNetAmount = saleNetAmount;
        this.returnNetAmount = returnNetAmount;
        this.shippingNetAmount = shippingNetAmount;
        this.taxAmount = taxAmount;
        this.cardAmount = cardAmount;
        this.pointDiscountAmount = pointDiscountAmount;
        this.soldQuantity = soldQuantity;
        this.returnedQuantity = returnedQuantity;
        DomainValidator.validate(this);
    }

    public long netProductSales() {
        return SalesNumbers.add(saleNetAmount, returnNetAmount);
    }

    public long netQuantity() {
        return SalesNumbers.add(soldQuantity, returnedQuantity);
    }
}
