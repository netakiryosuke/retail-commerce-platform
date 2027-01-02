package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.InspectedOrderReturnLine;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.valueobject.ReturnRequesterKind;
import com.netakiryosuke.ec.domain.valueobject.ReturnStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record OrderReturn(
        @NotNull
        UUID id,
        @NotNull
        UUID orderId,
        @NotNull
        UUID memberId,
        @NotNull
        ReturnStatus state,
        @NotNull
        Instant requestedAt,
        @NotBlank
        @CodePointLength(min = 1, max = 1000)
        String reason,
        @NotNull
        ReturnRequesterKind requesterKind,
        @CodePointLength(min = 1, max = 200)
        String verifiedCaseId,
        @CodePointLength(min = 1, max = 200)
        String inspectedBy,
        Instant decidedAt,
        @CodePointLength(min = 1, max = 200)
        String decisionReason,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version,
        @NotNull
        @Size(min = 1, max = 100)
        List<@NotNull @Valid OrderReturnLine> lines
) {
    public OrderReturn(UUID id, UUID orderId, UUID memberId, ReturnStatus state, Instant requestedAt, String reason,
            ReturnRequesterKind requesterKind, String verifiedCaseId, String inspectedBy,
            Instant decidedAt, String decisionReason, long version, List<OrderReturnLine> lines) {
        this.id = id;
        this.orderId = orderId;
        this.memberId = memberId;
        this.state = state;
        this.requestedAt = requestedAt;
        this.reason = reason;
        this.requesterKind = requesterKind;
        this.verifiedCaseId = verifiedCaseId;
        this.inspectedBy = inspectedBy;
        this.decidedAt = decidedAt;
        this.decisionReason = decisionReason;
        this.version = version;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        DomainValidator.validate(this);
        if (requesterKind == ReturnRequesterKind.STAFF
                ? verifiedCaseId == null || verifiedCaseId.isBlank()
                : verifiedCaseId != null) {
            throw new IllegalArgumentException("Return case reference is inconsistent");
        }
        validateLinesAndDecision();
    }

    public static OrderReturn request(UUID id, Order order, UUID confirmedShipmentId, Instant shippedAt,
            Instant requestedAt, String reason, ReturnRequesterKind requesterKind, String verifiedCaseId,
            List<OrderReturnLine> lines) {
        if (id == null || id.version() != 7 || id.variant() != 2 || order == null || confirmedShipmentId == null
                || shippedAt == null || requestedAt == null || shippedAt.isBefore(order.acceptedAt())
                || requestedAt.isBefore(shippedAt)
                || (order.state() != OrderStatus.SHIPPED && order.state() != OrderStatus.DELIVERED)) {
            throw new IllegalArgumentException("Order is not eligible for return");
        }
        ZoneId businessZone = ZoneId.of("Asia/Tokyo");
        if (requesterKind == ReturnRequesterKind.CUSTOMER && requestedAt.atZone(businessZone).toLocalDate()
                .isAfter(shippedAt.atZone(businessZone).toLocalDate().plusDays(14))) {
            throw new IllegalArgumentException("Customer return period has expired");
        }
        OrderReturn orderReturn = new OrderReturn(id, order.id(), order.memberId(), ReturnStatus.REQUESTED,
                requestedAt, reason, requesterKind, verifiedCaseId, null, null, null, 0, lines);
        if (orderReturn.lines.stream().anyMatch(line -> !confirmedShipmentId.equals(line.originalShipmentId()))) {
            throw new IllegalArgumentException("Return lines do not belong to confirmed shipment");
        }
        return orderReturn;
    }

    public OrderReturn inspect(List<InspectedOrderReturnLine> inspections, String inspector, Instant inspectedAt,
            String reasonCode, long expectedVersion) {
        requireState(ReturnStatus.REQUESTED, expectedVersion);
        if (inspections == null || inspections.size() != lines.size()) {
            throw new IllegalArgumentException("Inspection must cover each return line");
        }
        Map<UUID, InspectedOrderReturnLine> byOriginalLine = new HashMap<>();
        for (InspectedOrderReturnLine inspection : inspections) {
            if (inspection == null || byOriginalLine.putIfAbsent(inspection.originalLineId(), inspection) != null) {
                throw new IllegalArgumentException("Duplicate or invalid inspection");
            }
        }
        List<OrderReturnLine> inspectedLines = lines.stream()
                .map(line -> line.inspect(byOriginalLine.get(line.originalLineId()))).toList();
        ReturnStatus nextState = inspectedLines.stream().anyMatch(line -> line.approvedQuantity() > 0)
                ? ReturnStatus.APPROVED : ReturnStatus.REJECTED;
        return new OrderReturn(id, orderId, memberId, nextState, requestedAt, reason,
                requesterKind, verifiedCaseId, inspector, inspectedAt, reasonCode,
                Math.incrementExact(version), inspectedLines);
    }

    public OrderReturn cancel(long expectedVersion) {
        requireState(ReturnStatus.REQUESTED, expectedVersion);
        return transition(ReturnStatus.CANCELLED, lines);
    }

    public OrderReturn beginRefund(List<OrderReturnLine> allocatedLines, long expectedVersion) {
        requireState(ReturnStatus.APPROVED, expectedVersion);
        if (allocatedLines == null || allocatedLines.size() != lines.size()) {
            throw new IllegalArgumentException("Refund must cover each inspected return line");
        }
        Map<UUID, OrderReturnLine> byLineId = new HashMap<>();
        for (OrderReturnLine allocated : allocatedLines) {
            if (allocated == null || byLineId.putIfAbsent(allocated.lineId(), allocated) != null) {
                throw new IllegalArgumentException("Duplicate or invalid refund allocation");
            }
        }
        for (OrderReturnLine line : lines) {
            OrderReturnLine allocated = byLineId.get(line.lineId());
            if (allocated == null || !line.equals(new OrderReturnLine(allocated.returnId(), allocated.lineId(),
                    allocated.originalShipmentId(), allocated.originalLineId(), allocated.requestedQuantity(),
                    allocated.approvedQuantity(), allocated.resellableQuantity(), allocated.inspectionReason(),
                    null, null))) {
                throw new IllegalArgumentException("Refund allocation changes the inspection");
            }
        }
        return transition(ReturnStatus.REFUND_PENDING, allocatedLines);
    }

    public OrderReturn confirmRefund(long expectedVersion) {
        requireState(ReturnStatus.REFUND_PENDING, expectedVersion);
        return transition(ReturnStatus.REFUNDED, lines);
    }

    public OrderReturn complete(boolean requiredRestockConfirmed, long expectedVersion) {
        requireState(ReturnStatus.REFUNDED, expectedVersion);
        if (lines.stream().anyMatch(line -> line.resellableQuantity() > 0) && !requiredRestockConfirmed) {
            throw new IllegalStateException("Required restock has not been confirmed");
        }
        return transition(ReturnStatus.COMPLETED, lines);
    }

    public long reservedQuantity(UUID originalLineId) {
        return switch (state) {
            case REQUESTED -> lines.stream().filter(line -> line.originalLineId().equals(originalLineId))
                    .mapToLong(OrderReturnLine::requestedQuantity).sum();
            case APPROVED, REFUND_PENDING -> lines.stream().filter(line -> line.originalLineId().equals(originalLineId))
                    .mapToLong(OrderReturnLine::approvedQuantity).sum();
            default -> 0;
        };
    }

    public long completedQuantity(UUID originalLineId) {
        return switch (state) {
            case REFUNDED, COMPLETED -> lines.stream().filter(line -> line.originalLineId().equals(originalLineId))
                    .mapToLong(OrderReturnLine::approvedQuantity).sum();
            default -> 0;
        };
    }

    private void requireState(ReturnStatus expectedState, long expectedVersion) {
        if (state != expectedState || version != expectedVersion) {
            throw new IllegalStateException("Return state or version conflicts");
        }
    }

    private OrderReturn transition(ReturnStatus nextState, List<OrderReturnLine> nextLines) {
        return new OrderReturn(id, orderId, memberId, nextState, requestedAt, reason, requesterKind,
                verifiedCaseId, inspectedBy, decidedAt, decisionReason, Math.incrementExact(version), nextLines);
    }

    private void validateLinesAndDecision() {
        boolean inspected = state != ReturnStatus.REQUESTED && state != ReturnStatus.CANCELLED;
        if (inspected != (inspectedBy != null) || inspected != (decidedAt != null)
                || inspected != (decisionReason != null)
                || (inspected && (inspectedBy.isBlank() || decisionReason.isBlank()
                        || decidedAt.isBefore(requestedAt)))) {
            throw new IllegalArgumentException("Return decision is inconsistent");
        }
        boolean hasApproved = false;
        boolean allocated = state == ReturnStatus.REFUND_PENDING || state == ReturnStatus.REFUNDED
                || state == ReturnStatus.COMPLETED;
        Set<UUID> lineIds = new HashSet<>();
        Set<UUID> originalLineIds = new HashSet<>();
        UUID originalShipmentId = lines.getFirst().originalShipmentId();
        for (OrderReturnLine line : lines) {
            if (!id.equals(line.returnId()) || !lineIds.add(line.lineId())
                    || !originalLineIds.add(line.originalLineId())
                    || !originalShipmentId.equals(line.originalShipmentId())
                    || inspected != (line.approvedQuantity() != null)) {
                throw new IllegalArgumentException("Return line ownership or decision is inconsistent");
            }
            boolean approved = inspected && line.approvedQuantity() > 0;
            hasApproved |= approved;
            if ((allocated && approved) != (line.allocation() != null)) {
                throw new IllegalArgumentException("Return line allocation stage is inconsistent");
            }
        }
        if (hasApproved != (inspected && state != ReturnStatus.REJECTED)) {
            throw new IllegalArgumentException("Return state conflicts with approved quantities");
        }
    }

    @Override
    public String toString() {
        return "OrderReturn[redacted]";
    }
}
