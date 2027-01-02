package com.netakiryosuke.core.domain.event;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.CodePointLength;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record ShipmentEvent(
        @NotNull
        UUID eventId,
        @NotNull
        UUID orderId,
        @NotNull
        UUID memberId,
        @Positive
        @Max(SalesNumbers.MAX)
        long orderSequence,
        @NotNull
        Instant occurredAt,
        @NotNull
        @Valid
        BusinessKey businessKey,
        @NotNull
        @CodePointLength(max = 200)
        String correlationId,
        @NotNull
        @Valid
        PayloadHash payloadHash,
        @NotNull
        UUID shipmentId,
        UUID pointReservationId,
        @NotNull
        @Valid
        LedgerAmounts amounts,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long earnedPoints,
        @NotNull
        @CodePointLength(max = 200)
        String earnRuleVersion,
        @NotEmpty
        List<@NotNull @Valid ShipmentEventLine> lines) {

    public ShipmentEvent(UUID eventId, UUID orderId, UUID memberId, long orderSequence, Instant occurredAt,
            BusinessKey businessKey, String correlationId, PayloadHash payloadHash, UUID shipmentId,
            UUID pointReservationId, LedgerAmounts amounts, long earnedPoints, String earnRuleVersion,
            List<ShipmentEventLine> lines) {
        this.eventId = eventId;
        this.orderId = orderId;
        this.memberId = memberId;
        this.orderSequence = orderSequence;
        this.occurredAt = occurredAt;
        this.businessKey = businessKey;
        this.correlationId = correlationId;
        this.payloadHash = payloadHash;
        this.shipmentId = shipmentId;
        this.pointReservationId = pointReservationId;
        this.amounts = amounts;
        this.earnedPoints = earnedPoints;
        this.earnRuleVersion = earnRuleVersion;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        DomainValidator.validate(this);
        if (orderSequence != 2 || !amounts.isNonnegative()
                || ((amounts.discountAmount() == 0) != (pointReservationId == null))) {
            throw new IllegalArgumentException("Invalid shipment event");
        }
        Set<UUID> lineIds = new HashSet<>();
        LedgerAmounts total = LedgerAmounts.zero();
        long totalEarned = 0;
        boolean shippingLineSeen = false;
        for (ShipmentEventLine line : this.lines) {
            if (!lineIds.add(line.lineId())) {
                throw new IllegalArgumentException("Duplicate shipment event line");
            }
            if (line.lineType() == SaleLineType.SHIPPING) {
                if (shippingLineSeen) {
                    throw new IllegalArgumentException("Duplicate shipment event shipping line");
                }
                shippingLineSeen = true;
            }
            total = total.plus(line.amounts());
            totalEarned = SalesNumbers.add(totalEarned, line.earnedPoints());
        }
        if (!amounts.equals(total) || earnedPoints != totalEarned) {
            throw new IllegalArgumentException("Shipment event totals differ from lines");
        }
    }

    @Override
    public String toString() {
        return "ShipmentEvent[redacted]";
    }
}
