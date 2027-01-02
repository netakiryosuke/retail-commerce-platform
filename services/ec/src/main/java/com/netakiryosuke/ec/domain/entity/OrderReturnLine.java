package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.InspectedOrderReturnLine;
import com.netakiryosuke.ec.domain.valueobject.ReturnAllocation;
import com.netakiryosuke.ec.domain.valueobject.ReturnQuantityAvailability;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record OrderReturnLine(
        @NotNull
        UUID returnId,
        @NotNull
        UUID lineId,
        @NotNull
        UUID originalShipmentId,
        @NotNull
        UUID originalLineId,
        @Positive
        @Max(9_007_199_254_740_991L)
        long requestedQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        Long approvedQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        Long resellableQuantity,
        @CodePointLength(min = 1, max = 200)
        String inspectionReason,
        @Valid
        ReturnAllocation allocation,
        @Positive
        @Max(9_007_199_254_740_991L)
        Long firstUnitOrdinal
) {
    public OrderReturnLine(UUID returnId, UUID lineId, UUID originalShipmentId, UUID originalLineId,
            long requestedQuantity, Long approvedQuantity, Long resellableQuantity, String inspectionReason,
            ReturnAllocation allocation, Long firstUnitOrdinal) {
        this.returnId = returnId;
        this.lineId = lineId;
        this.originalShipmentId = originalShipmentId;
        this.originalLineId = originalLineId;
        this.requestedQuantity = requestedQuantity;
        this.approvedQuantity = approvedQuantity;
        this.resellableQuantity = resellableQuantity;
        this.inspectionReason = inspectionReason;
        this.allocation = allocation;
        this.firstUnitOrdinal = firstUnitOrdinal;
        DomainValidator.validate(this);
        boolean inspected = approvedQuantity != null;
        if (inspected != (resellableQuantity != null) || inspected != (inspectionReason != null)
                || (inspected && (approvedQuantity > requestedQuantity || resellableQuantity > approvedQuantity
                        || inspectionReason.isBlank()))) {
            throw new IllegalArgumentException("Return line inspection is inconsistent");
        }
        if ((allocation != null) != (firstUnitOrdinal != null)
                || (allocation != null && (!inspected || approvedQuantity == 0
                        || approvedQuantity - 1 > 9_007_199_254_740_991L - firstUnitOrdinal))) {
            throw new IllegalArgumentException("Return line allocation is inconsistent");
        }
    }

    public static OrderReturnLine request(UUID returnId, UUID lineId, UUID originalShipmentId, UUID originalLineId,
            long requestedQuantity, ReturnQuantityAvailability availability) {
        if (availability == null || !availability.canReserve(requestedQuantity)) {
            throw new IllegalArgumentException("Insufficient return quantity");
        }
        return new OrderReturnLine(returnId, lineId, originalShipmentId, originalLineId, requestedQuantity,
                null, null, null, null, null);
    }

    public OrderReturnLine inspect(InspectedOrderReturnLine inspection) {
        if (approvedQuantity != null) {
            throw new IllegalStateException("Return line has already been inspected");
        }
        if (inspection == null || !originalLineId.equals(inspection.originalLineId())
                || inspection.receivedQuantity() > requestedQuantity) {
            throw new IllegalArgumentException("Return line inspection does not match request");
        }
        return new OrderReturnLine(returnId, lineId, originalShipmentId, originalLineId, requestedQuantity,
                inspection.approvedQuantity(), inspection.resellableQuantity(), inspection.reasonCode(), null, null);
    }

    public OrderReturnLine allocate(ReturnAllocation original, ReturnAllocation remaining, ReturnAllocation fixedAllocation,
            long shippedQuantity, long completedQuantity) {
        if (approvedQuantity == null || approvedQuantity == 0 || allocation != null) {
            throw new IllegalStateException("Return line is not eligible for allocation");
        }
        if (original == null || remaining == null || fixedAllocation == null || !remaining.isWithin(original)
                || !fixedAllocation.isWithin(remaining)
                || fixedAllocation.usedPoints() != ReturnAllocation.pointsForUnits(original.usedPoints(),
                        shippedQuantity, completedQuantity, approvedQuantity)
                || fixedAllocation.earnedPoints() != ReturnAllocation.pointsForUnits(original.earnedPoints(),
                        shippedQuantity, completedQuantity, approvedQuantity)
                || (completedQuantity == 0 && !remaining.equals(original))
                || (approvedQuantity == shippedQuantity - completedQuantity && !fixedAllocation.equals(remaining))) {
            throw new IllegalArgumentException("Return allocation conflicts with original shipment");
        }
        return new OrderReturnLine(returnId, lineId, originalShipmentId, originalLineId, requestedQuantity,
                approvedQuantity, resellableQuantity, inspectionReason, fixedAllocation, completedQuantity + 1);
    }

    @Override
    public String toString() {
        return "OrderReturnLine[redacted]";
    }
}
