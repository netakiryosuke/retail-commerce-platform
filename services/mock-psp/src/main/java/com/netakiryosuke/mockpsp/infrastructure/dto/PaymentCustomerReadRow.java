package com.netakiryosuke.mockpsp.infrastructure.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record PaymentCustomerReadRow(
    UUID paymentCustomerId,
    String merchantId,
    UUID merchantCustomerReference,
    UUID paymentMethodId,
    UUID methodCustomerId,
    String mockInstrumentCode,
    String state,
    String brand,
    String lastFour,
    OffsetDateTime createdAt
) {
    @Override
    public String toString() {
        return "PaymentCustomerReadRow[redacted]";
    }
}
