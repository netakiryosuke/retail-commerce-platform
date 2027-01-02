package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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

    public static void validateAllocation(List<ShipmentLineTax> allocations) {
        Map<Integer, List<ShipmentLineTax>> rates = allocations.stream().collect(Collectors.groupingBy(allocation -> allocation.taxableLine().taxRateBps()));
        for (List<ShipmentLineTax> rateLines : rates.values()) {
            long remainders = rateLines.stream().mapToLong(allocation ->
                    allocation.taxableLine().fractionalTaxNumerator()).sum();
            long remainingYen = remainders / rateLines.getFirst().taxableLine().taxDenominator();
            List<ShipmentLineTax> ranked = rateLines.stream().sorted(Comparator
                    .<ShipmentLineTax>comparingLong(allocation -> allocation.taxableLine().fractionalTaxNumerator())
                    .reversed().thenComparing(allocation -> allocation.taxableLine().lineId().toString())).toList();
            for (int index = 0; index < ranked.size(); index++) {
                ShipmentLineTax allocation = ranked.get(index);
                long expectedTax = allocation.taxableLine().wholeYenTax() + (index < remainingYen ? 1 : 0);
                if (allocation.taxAmount() != expectedTax) {
                    throw new IllegalArgumentException("Shipment tax allocation conflicts");
                }
            }
        }
    }
}
