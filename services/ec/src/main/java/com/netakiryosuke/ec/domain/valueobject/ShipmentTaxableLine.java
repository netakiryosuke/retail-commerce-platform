package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigInteger;
import java.util.Objects;
import java.util.UUID;

public record ShipmentTaxableLine(
        @NotNull
        UUID lineId,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long chargeAmount,
        @PositiveOrZero
        @Max(10000)
        int taxRateBps
) {
    public ShipmentTaxableLine(UUID lineId, long chargeAmount, int taxRateBps) {
        this.lineId = lineId;
        this.chargeAmount = chargeAmount;
        this.taxRateBps = taxRateBps;
        DomainValidator.validate(this);
    }

    public static ShipmentTaxableLine fromOrderLine(UUID shipmentLineId, OrderLine orderLine, int confirmedTaxRateBps) {
        Objects.requireNonNull(orderLine);
        return new ShipmentTaxableLine(shipmentLineId, orderLine.chargeAmount(), confirmedTaxRateBps);
    }

    public long wholeYenTax() {
        return taxNumerator().divide(BigInteger.valueOf(taxDenominator())).longValueExact();
    }

    public long fractionalTaxNumerator() {
        return taxNumerator().remainder(BigInteger.valueOf(taxDenominator())).longValueExact();
    }

    public int taxDenominator() {
        return 10000 + taxRateBps;
    }

    private BigInteger taxNumerator() {
        return BigInteger.valueOf(chargeAmount).multiply(BigInteger.valueOf(taxRateBps));
    }
}
