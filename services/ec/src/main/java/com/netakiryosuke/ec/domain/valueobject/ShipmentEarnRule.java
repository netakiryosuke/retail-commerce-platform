package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigInteger;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ShipmentEarnRule(
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String version,
        @Positive
        @Max(9_007_199_254_740_991L)
        long unitYen,
        @Positive
        @Max(9_007_199_254_740_991L)
        long pointsPerUnit
) {
    public ShipmentEarnRule(String version, long unitYen, long pointsPerUnit) {
        this.version = version;
        this.unitYen = unitYen;
        this.pointsPerUnit = pointsPerUnit;
        DomainValidator.validate(this);
    }

    public Map<UUID, Long> allocate(List<ShipmentLineTax> eligible) {
        long eligibleNet = eligible.stream().mapToLong(ShipmentLineTax::netAmount).sum();
        long totalEarned = Math.multiplyExact(eligibleNet / unitYen, pointsPerUnit);
        if (totalEarned > 9_007_199_254_740_991L) {
            throw new IllegalArgumentException("Shipment earned points exceed maximum");
        }
        return Map.copyOf(allocatePoints(eligible, eligibleNet, totalEarned));
    }

    private Map<UUID, Long> allocatePoints(List<ShipmentLineTax> eligible, long eligibleNet, long totalEarned) {
        Map<UUID, Long> earnedByLine = new HashMap<>();
        if (totalEarned == 0) {
            return earnedByLine;
        }
        BigInteger denominator = BigInteger.valueOf(eligibleNet);
        Map<UUID, BigInteger> remainders = new HashMap<>();
        long assigned = 0;
        for (ShipmentLineTax allocation : eligible) {
            UUID lineId = allocation.taxableLine().lineId();
            BigInteger[] quotientRemainder = BigInteger.valueOf(allocation.netAmount())
                    .multiply(BigInteger.valueOf(totalEarned)).divideAndRemainder(denominator);
            long floor = quotientRemainder[0].longValueExact();
            earnedByLine.put(lineId, floor);
            remainders.put(lineId, quotientRemainder[1]);
            assigned = Math.addExact(assigned, floor);
        }
        List<UUID> ranked = remainders.keySet().stream()
                .sorted(Comparator.<UUID, BigInteger>comparing(remainders::get).reversed()
                        .thenComparing(UUID::toString))
                .toList();
        for (int index = 0; index < totalEarned - assigned; index++) {
            earnedByLine.compute(ranked.get(index), (lineId, floor) -> Math.incrementExact(floor));
        }
        return earnedByLine;
    }

}
