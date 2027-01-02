package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public record InventoryReservation(
        @NotNull
        @Valid
        ReservationId id,
        @NotNull
        @Valid
        CheckoutId checkoutId,
        @Valid
        OrderId orderId,
        @NotNull
        InventoryReservationState state,
        @NotNull
        @Size(min = 1, max = 100)
        List<@NotNull @Valid InventoryReservationLine> lines,
        @NotNull
        Instant createdAt,
        @NotNull
        Instant expiresAt,
        Instant evaluatedAt,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long version,
        ReleaseReason releaseReason
) {
    private static final Duration MAX_HOLD = Duration.ofMinutes(20);
    private static final Duration MIN_PAYMENT_HOLD = Duration.ofMinutes(5);

    public InventoryReservation(ReservationId id, CheckoutId checkoutId, OrderId orderId,
            InventoryReservationState state, List<InventoryReservationLine> lines, Instant createdAt,
            Instant expiresAt, long version, ReleaseReason releaseReason) {
        this(id, checkoutId, orderId, state, lines, createdAt, expiresAt, null, version, releaseReason);
    }

    public InventoryReservation(ReservationId id, CheckoutId checkoutId, OrderId orderId,
            InventoryReservationState state, List<InventoryReservationLine> lines, Instant createdAt,
            Instant expiresAt, Instant evaluatedAt, long version, ReleaseReason releaseReason) {
        this.id = id;
        this.checkoutId = checkoutId;
        this.orderId = orderId;
        this.state = state;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.evaluatedAt = evaluatedAt;
        this.version = version;
        this.releaseReason = releaseReason;
        DomainValidator.validate(this);
        validateStoredState();
    }

    private void validateStoredState() {
        if (createdAt.getNano() % 1_000 != 0 || expiresAt.getNano() % 1_000 != 0
                || (evaluatedAt != null && evaluatedAt.getNano() % 1_000 != 0)) {
            throw new IllegalArgumentException("Invalid inventory reservation time precision");
        }
        if (evaluatedAt != null && evaluatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("Inventory reservation evaluation precedes creation");
        }
        if (expiresAt.isBefore(createdAt) || Duration.between(createdAt, expiresAt).compareTo(MAX_HOLD) > 0) {
            throw new IllegalArgumentException("Invalid inventory reservation expiry");
        }
        if (state == InventoryReservationState.HELD && evaluatedAt != null && !evaluatedAt.isBefore(expiresAt)) {
            throw new IllegalArgumentException("Evaluated inventory reservation state is inconsistent with expiry");
        }
        if (lines.stream().map(InventoryReservationLine::skuId).distinct().count() != lines.size()) {
            throw new IllegalArgumentException("Duplicate inventory reservation SKU");
        }
        if ((state == InventoryReservationState.HELD || state == InventoryReservationState.EXPIRED) && orderId != null
                || (state == InventoryReservationState.COMMITTED || state == InventoryReservationState.SHIPPED)
                && orderId == null) {
            throw new IllegalArgumentException("Invalid inventory reservation order");
        }
        if ((state == InventoryReservationState.RELEASED) != (releaseReason != null)
                || releaseReason == ReleaseReason.ORDER_CANCELLED && orderId == null) {
            throw new IllegalArgumentException("Invalid inventory reservation release reason");
        }
    }

    public InventoryReservation evaluate(Instant evaluationTime) {
        Objects.requireNonNull(evaluationTime);
        if (evaluatedAt != null && evaluationTime.isBefore(evaluatedAt)) {
            throw new IllegalArgumentException("Inventory reservation evaluation time cannot move backwards");
        }
        InventoryReservationState effectiveState = state == InventoryReservationState.HELD
                && !evaluationTime.isBefore(expiresAt) ? InventoryReservationState.EXPIRED : state;
        return new InventoryReservation(id, checkoutId, orderId, effectiveState, lines, createdAt,
                expiresAt, evaluationTime, version, releaseReason);
    }

    public InventoryReservationState evaluatedState() {
        if (evaluatedAt == null) {
            throw new IllegalStateException("Inventory reservation has not been evaluated");
        }
        return state;
    }

    public boolean holdsStock() {
        InventoryReservationState evaluatedState = evaluatedState();
        return evaluatedState == InventoryReservationState.HELD || evaluatedState == InventoryReservationState.COMMITTED;
    }

    public long effectiveReservedQuantity(SkuId skuId) {
        Objects.requireNonNull(skuId);
        if (!holdsStock()) {
            return 0;
        }
        return lines.stream()
                .filter(line -> skuId.equals(line.skuId()))
                .mapToLong(InventoryReservationLine::quantity)
                .findFirst()
                .orElse(0);
    }

    public InventoryReservation extend() {
        if (evaluatedState() != InventoryReservationState.HELD) {
            throw new IllegalStateException("Only an effective held inventory reservation may be extended");
        }
        if (Duration.between(evaluatedAt, expiresAt).compareTo(MIN_PAYMENT_HOLD) >= 0) {
            return this;
        }
        if (Duration.between(createdAt, evaluatedAt).plus(MIN_PAYMENT_HOLD).compareTo(MAX_HOLD) > 0) {
            throw new IllegalStateException("Inventory reservation cannot secure the required payment time");
        }
        return new InventoryReservation(id, checkoutId, orderId, state, lines, createdAt,
                evaluatedAt.plus(MIN_PAYMENT_HOLD), evaluatedAt, Math.incrementExact(version), releaseReason);
    }

    public InventoryReservation commit(OrderId committedOrderId) {
        Objects.requireNonNull(committedOrderId);
        if (evaluatedState() != InventoryReservationState.HELD) {
            throw new IllegalStateException("Only an effective held inventory reservation may be committed");
        }
        return new InventoryReservation(id, checkoutId, committedOrderId, InventoryReservationState.COMMITTED,
                lines, createdAt, expiresAt, evaluatedAt, Math.incrementExact(version), null);
    }

    public InventoryReservation release(ReleaseReason reason, java.util.Optional<OrderId> targetOrderId) {
        Objects.requireNonNull(reason);
        Objects.requireNonNull(targetOrderId);
        InventoryReservationState current = evaluatedState();
        if (reason == ReleaseReason.ORDER_CANCELLED
                && (orderId == null || !targetOrderId.equals(java.util.Optional.of(orderId)))) {
            throw new IllegalStateException("Inventory reservation order does not match");
        }
        if (orderId != null && !targetOrderId.equals(java.util.Optional.of(orderId))) {
            throw new IllegalStateException("Inventory reservation order does not match");
        }
        if (current == InventoryReservationState.RELEASED) {
            if (releaseReason != reason) {
                throw new IllegalStateException("Inventory reservation release reason differs");
            }
            return this;
        }
        if (current == InventoryReservationState.EXPIRED && reason == ReleaseReason.PRE_ORDER_COMPENSATION) {
            return this;
        }
        if (current != InventoryReservationState.HELD && current != InventoryReservationState.COMMITTED) {
            throw new IllegalStateException("Inventory reservation cannot be released");
        }
        return new InventoryReservation(id, checkoutId, orderId, InventoryReservationState.RELEASED,
                lines, createdAt, expiresAt, evaluatedAt, Math.incrementExact(version), reason);
    }

    public InventoryReservation ship(OrderId shippedOrderId) {
        Objects.requireNonNull(shippedOrderId);
        if (evaluatedState() != InventoryReservationState.COMMITTED) {
            throw new IllegalStateException("Only a committed inventory reservation may be shipped");
        }
        if (!orderId.equals(shippedOrderId)) {
            throw new IllegalStateException("Inventory reservation order does not match");
        }
        return new InventoryReservation(id, checkoutId, orderId, InventoryReservationState.SHIPPED,
                lines, createdAt, expiresAt, evaluatedAt, Math.incrementExact(version), null);
    }
}
