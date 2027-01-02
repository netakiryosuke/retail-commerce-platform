package com.netakiryosuke.core.infrastructure.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record MonthlyMarginSummaryRow(
        LocalDate monthStart,
        BigDecimal netProductSales,
        BigDecimal expectedCostAmount,
        BigDecimal returnLoss) {

    @Override
    public String toString() {
        return "MonthlyMarginSummaryRow[redacted]";
    }
}
