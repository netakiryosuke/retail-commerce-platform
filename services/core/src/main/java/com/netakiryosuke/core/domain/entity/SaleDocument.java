package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.shared.SalesIdentifier;
import com.netakiryosuke.core.domain.shared.SalesNumbers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record SaleDocument(
        @NotNull
        UUID id,
        @NotNull
        UUID orderId,
        @NotNull
        UUID sourceShipmentId,
        @NotNull
        UUID eventId,
        @NotNull
        @Valid
        PostingTime postingTime,
        @NotNull
        @Valid
        LedgerAmounts amounts,
        @NotEmpty
        List<@NotNull @Valid SaleLine> lines) {

    public SaleDocument(UUID id, UUID orderId, UUID sourceShipmentId, UUID eventId, PostingTime postingTime,
            LedgerAmounts amounts, List<SaleLine> lines) {
        this.id = id;
        this.orderId = orderId;
        this.sourceShipmentId = sourceShipmentId;
        this.eventId = eventId;
        this.postingTime = postingTime;
        this.amounts = amounts;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        DomainValidator.validate(this);
        Set<UUID> ids = new HashSet<>();
        Set<UUID> sourceIds = new HashSet<>();
        LedgerAmounts sum = LedgerAmounts.zero();
        boolean shippingLineSeen = false;
        for (SaleLine line : this.lines) {
            if (!ids.add(line.id()) || !sourceIds.add(line.sourceLineId())) {
                throw new IllegalArgumentException("Duplicate sale line");
            }
            if (line.lineType() == SaleLineType.SHIPPING) {
                if (shippingLineSeen) {
                    throw new IllegalArgumentException("Duplicate shipping line");
                }
                shippingLineSeen = true;
            }
            sum = sum.plus(line.amounts());
        }
        if (!sum.equals(amounts)) {
            throw new IllegalArgumentException("Sale document totals differ from lines");
        }
        costAmount();
        earnedPoints();
    }

    public static SaleDocument post(UUID id, UUID orderId, UUID shipmentId, UUID eventId,
            PostingTime postingTime, LedgerAmounts amounts, List<SaleLine> lines) {
        SaleDocument document = new SaleDocument(id, orderId, shipmentId, eventId, postingTime, amounts, lines);
        SalesIdentifier.requireNewId(id);
        document.lines.forEach(line -> SalesIdentifier.requireNewId(line.id()));
        return document;
    }

    public long costAmount() {
        return lines.stream().mapToLong(SaleLine::costAmount).reduce(0, SalesNumbers::add);
    }

    public long earnedPoints() {
        return lines.stream().mapToLong(SaleLine::earnedPoints).reduce(0, SalesNumbers::add);
    }
}
