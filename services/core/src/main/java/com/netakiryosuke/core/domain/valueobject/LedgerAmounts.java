package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record LedgerAmounts(
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long grossAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long discountAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long netAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long taxAmount,
        @Min(-SalesNumbers.MAX)
        @Max(SalesNumbers.MAX)
        long chargeAmount) {

    public LedgerAmounts(long grossAmount, long discountAmount, long netAmount, long taxAmount, long chargeAmount) {
        this.grossAmount = grossAmount;
        this.discountAmount = discountAmount;
        this.netAmount = netAmount;
        this.taxAmount = taxAmount;
        this.chargeAmount = chargeAmount;
        DomainValidator.validate(this);
        if ((!isNonnegative() && !isNonpositive())
                || Math.subtractExact(grossAmount, discountAmount) != chargeAmount
                || Math.addExact(netAmount, taxAmount) != chargeAmount) {
            throw new IllegalArgumentException("Inconsistent ledger amounts");
        }
    }

    public static LedgerAmounts zero() {
        return new LedgerAmounts(0, 0, 0, 0, 0);
    }

    public boolean isNonnegative() {
        return grossAmount >= 0 && discountAmount >= 0 && netAmount >= 0 && taxAmount >= 0 && chargeAmount >= 0;
    }

    public boolean isNonpositive() {
        return grossAmount <= 0 && discountAmount <= 0 && netAmount <= 0 && taxAmount <= 0 && chargeAmount <= 0;
    }

    public LedgerAmounts plus(LedgerAmounts other) {
        return new LedgerAmounts(SalesNumbers.add(grossAmount, other.grossAmount),
                SalesNumbers.add(discountAmount, other.discountAmount), SalesNumbers.add(netAmount, other.netAmount),
                SalesNumbers.add(taxAmount, other.taxAmount), SalesNumbers.add(chargeAmount, other.chargeAmount));
    }

    public LedgerAmounts reverse() {
        return new LedgerAmounts(-grossAmount, -discountAmount, -netAmount, -taxAmount, -chargeAmount);
    }

    public boolean exceeds(LedgerAmounts ceiling) {
        return grossAmount > ceiling.grossAmount || discountAmount > ceiling.discountAmount
                || netAmount > ceiling.netAmount || taxAmount > ceiling.taxAmount || chargeAmount > ceiling.chargeAmount;
    }
}
