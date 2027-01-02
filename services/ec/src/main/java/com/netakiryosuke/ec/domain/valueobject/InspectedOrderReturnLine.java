package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record InspectedOrderReturnLine(
        @NotNull
        UUID originalLineId,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long receivedQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long approvedQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long resellableQuantity,
        @NotBlank
        @CodePointLength(min = 1, max = 200)
        String reasonCode
) {
    public InspectedOrderReturnLine(UUID originalLineId, long receivedQuantity, long approvedQuantity,
            long resellableQuantity, String reasonCode) {
        this.originalLineId = originalLineId;
        this.receivedQuantity = receivedQuantity;
        this.approvedQuantity = approvedQuantity;
        this.resellableQuantity = resellableQuantity;
        this.reasonCode = reasonCode;
        DomainValidator.validate(this);
        if (resellableQuantity > approvedQuantity || approvedQuantity > receivedQuantity) {
            throw new IllegalArgumentException("Inspected return quantities are inconsistent");
        }
    }
}
