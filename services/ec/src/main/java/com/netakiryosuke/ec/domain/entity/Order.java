package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record Order(
        @NotNull
        UUID id,
        @NotNull
        @CodePointLength(min = 1, max = 64)
        String orderNumber,
        @NotNull
        UUID checkoutId,
        @NotNull
        UUID attemptId,
        @NotNull
        UUID memberId,
        @NotNull
        OrderStatus state,
        Instant lastTradeCompletedAt,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long agreedGrossYen,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long agreedChargeYen,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long agreedDiscountYen,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long agreedShippingYen,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long pointTotal,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String earnedRuleVersion,
        UUID pspAuthorizationId,
        @NotNull
        UUID inventoryReservationId,
        UUID pointReservationId,
        @NotNull
        Instant acceptedAt,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version,
        @NotNull
        @Size(min = 1, max = 100)
        List<@NotNull @Valid OrderLine> lines
) {
    public Order(UUID id, String orderNumber, UUID checkoutId, UUID attemptId, UUID memberId,
            OrderStatus state, Instant lastTradeCompletedAt, long agreedGrossYen, long agreedChargeYen,
            long agreedDiscountYen, long agreedShippingYen, long pointTotal, String earnedRuleVersion,
            UUID pspAuthorizationId, UUID inventoryReservationId, UUID pointReservationId, Instant acceptedAt,
            long version, List<OrderLine> lines) {
        this.id = id;
        this.orderNumber = orderNumber;
        this.checkoutId = checkoutId;
        this.attemptId = attemptId;
        this.memberId = memberId;
        this.state = state;
        this.lastTradeCompletedAt = lastTradeCompletedAt;
        this.agreedGrossYen = agreedGrossYen;
        this.agreedChargeYen = agreedChargeYen;
        this.agreedDiscountYen = agreedDiscountYen;
        this.agreedShippingYen = agreedShippingYen;
        this.pointTotal = pointTotal;
        this.earnedRuleVersion = earnedRuleVersion;
        this.pspAuthorizationId = pspAuthorizationId;
        this.inventoryReservationId = inventoryReservationId;
        this.pointReservationId = pointReservationId;
        this.acceptedAt = acceptedAt;
        this.version = version;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        DomainValidator.validate(this);
        validateAmounts();
        if ((pspAuthorizationId == null) != (agreedChargeYen == 0)
                || (pointReservationId == null) != (pointTotal == 0)) {
            throw new IllegalArgumentException("Order payment or point reservation is inconsistent");
        }
        boolean tradeCompleted = state == OrderStatus.CANCELLED || state == OrderStatus.DELIVERED;
        if (tradeCompleted != (lastTradeCompletedAt != null)
                || (lastTradeCompletedAt != null && lastTradeCompletedAt.isBefore(acceptedAt))) {
            throw new IllegalArgumentException("Order trade completion is inconsistent");
        }
    }

    /**
     * 正規の購入試行に対する全外部成功を確認した成立TXで、確定した購入条件から生成する。
     */
    public static Order accept(UUID id, String orderNumber, UUID checkoutId, UUID attemptId, UUID memberId,
            long agreedGrossYen, long agreedChargeYen, long agreedDiscountYen, long agreedShippingYen,
            long pointTotal, String earnedRuleVersion, UUID pspAuthorizationId, UUID inventoryReservationId,
            UUID pointReservationId, Instant acceptedAt, List<OrderLine> lines) {
        if (id == null || id.version() != 7 || id.variant() != 2) {
            throw new IllegalArgumentException("Invalid generated order identifier");
        }
        return new Order(id, orderNumber, checkoutId, attemptId, memberId, OrderStatus.ACCEPTED, null,
                agreedGrossYen, agreedChargeYen, agreedDiscountYen, agreedShippingYen, pointTotal,
                earnedRuleVersion, pspAuthorizationId, inventoryReservationId, pointReservationId, acceptedAt,
                0, lines);
    }

    public Order prepareShipment(long expectedVersion) {
        return transition(OrderStatus.ACCEPTED, OrderStatus.PREPARING, expectedVersion, null);
    }

    public Order beginCancellation(long expectedVersion) {
        return transition(OrderStatus.ACCEPTED, OrderStatus.CANCEL_PENDING, expectedVersion, null);
    }

    /**
     * 外部補償がすべて確定した時点でのみ呼び出す。
     */
    public Order completeCancellation(long expectedVersion, Instant completedAt) {
        return transition(OrderStatus.CANCEL_PENDING, OrderStatus.CANCELLED, expectedVersion, completedAt);
    }

    public Order beginShipment(long expectedVersion) {
        return transition(OrderStatus.PREPARING, OrderStatus.SHIPPING_PENDING, expectedVersion, null);
    }

    public Order markPaymentAttention(long expectedVersion) {
        return transition(OrderStatus.SHIPPING_PENDING, OrderStatus.PAYMENT_ATTENTION, expectedVersion, null);
    }

    /**
     * capture、ポイント予約保証、在庫出荷および出荷税内訳の確定と同じローカルTXで呼び出す。
     */
    public Order confirmShipment(long expectedVersion) {
        return transition(OrderStatus.SHIPPING_PENDING, OrderStatus.SHIPPED, expectedVersion, null);
    }

    public Order completeDelivery(long expectedVersion, Instant completedAt) {
        return transition(OrderStatus.SHIPPED, OrderStatus.DELIVERED, expectedVersion, completedAt);
    }

    private Order transition(OrderStatus expectedState, OrderStatus nextState, long expectedVersion,
            Instant completedAt) {
        if (state != expectedState || version != expectedVersion) {
            throw new IllegalStateException("Order state or version conflicts");
        }
        return new Order(id, orderNumber, checkoutId, attemptId, memberId, nextState, completedAt,
                agreedGrossYen, agreedChargeYen, agreedDiscountYen, agreedShippingYen, pointTotal,
                earnedRuleVersion, pspAuthorizationId, inventoryReservationId, pointReservationId, acceptedAt,
                Math.incrementExact(version), lines);
    }

    private void validateAmounts() {
        Set<UUID> lineIds = new HashSet<>();
        Set<UUID> checkoutLineIds = new HashSet<>();
        Set<UUID> skuIds = new HashSet<>();
        long gross = 0;
        long discount = 0;
        long points = 0;
        long charge = 0;
        for (OrderLine line : lines) {
            if (!id.equals(line.orderId()) || !lineIds.add(line.lineId())
                    || !checkoutLineIds.add(line.sourceCheckoutLineId()) || !skuIds.add(line.skuId())) {
                throw new IllegalArgumentException("Order line ownership or uniqueness is inconsistent");
            }
            gross = Math.addExact(gross, line.grossAmount());
            discount = Math.addExact(discount, line.allocatedDiscount());
            points = Math.addExact(points, line.usedPoints());
            charge = Math.addExact(charge, line.chargeAmount());
        }
        if (gross != agreedGrossYen || discount != agreedDiscountYen || points != pointTotal
                || Math.addExact(charge, agreedShippingYen) != agreedChargeYen
                || discount > gross || Math.addExact(gross - discount, agreedShippingYen) != agreedChargeYen) {
            throw new IllegalArgumentException("Order amounts are inconsistent");
        }
    }

    @Override
    public String toString() {
        return "Order[redacted]";
    }
}
