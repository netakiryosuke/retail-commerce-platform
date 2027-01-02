package com.netakiryosuke.core.infrastructure.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PeriodSalesSummaryRow(
        LocalDate periodStart,
        BigDecimal saleNetAmount,
        BigDecimal returnNetAmount,
        BigDecimal shippingNetAmount,
        BigDecimal taxAmount,
        BigDecimal cardAmount,
        BigDecimal pointDiscountAmount,
        BigDecimal soldQuantity,
        BigDecimal returnedQuantity) {
}
