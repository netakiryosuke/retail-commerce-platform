package com.netakiryosuke.core.infrastructure.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PeriodMarginSummaryRow(
        LocalDate periodStart,
        BigDecimal netProductSales,
        BigDecimal expectedCostAmount,
        BigDecimal returnLoss) {

    @Override
    public String toString() {
        return "PeriodMarginSummaryRow[redacted]";
    }
}
