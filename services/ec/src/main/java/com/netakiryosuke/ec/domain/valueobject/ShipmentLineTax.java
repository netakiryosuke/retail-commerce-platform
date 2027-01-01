package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record ShipmentLineTax(
        @NotNull
        @Valid
        ShipmentTaxableLine taxableLine,
        @PositiveOrZero
        long taxAmount
) {
    public ShipmentLineTax(ShipmentTaxableLine taxableLine, long taxAmount) {
        this.taxableLine = taxableLine;
        this.taxAmount = taxAmount;
        DomainValidator.validate(this);
        long wholeYenTax = taxableLine.wholeYenTax();
        if (taxAmount != wholeYenTax
                && (taxableLine.fractionalTaxNumerator() == 0 || taxAmount != wholeYenTax + 1)) {
            throw new IllegalArgumentException("明細税額が配賦可能な範囲を超えています");
        }
    }

    public long netAmount() {
        return taxableLine.chargeAmount() - taxAmount;
    }
}
