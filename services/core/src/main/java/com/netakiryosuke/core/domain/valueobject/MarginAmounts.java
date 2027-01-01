package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.PositiveOrZero;

public record MarginAmounts(
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long netProductSales,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long expectedCostAmount,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long returnLoss
) {
    public MarginAmounts(long netProductSales, long expectedCostAmount, long returnLoss) {
        this.netProductSales = netProductSales;
        this.expectedCostAmount = expectedCostAmount;
        this.returnLoss = returnLoss;
        DomainValidator.validate(this);
        expectedProfitAfterLoss();
    }

    public long expectedGrossProfit() {
        return SalesNumbers.checked(Math.subtractExact(netProductSales, expectedCostAmount));
    }

    public long expectedProfitAfterLoss() {
        return SalesNumbers.checked(Math.subtractExact(expectedGrossProfit(), returnLoss));
    }

    @Override
    public String toString() {
        return "MarginAmounts[redacted]";
    }
}
