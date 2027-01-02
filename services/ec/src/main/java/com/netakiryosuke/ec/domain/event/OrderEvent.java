package com.netakiryosuke.ec.domain.event;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.entity.Shipment;
import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record OrderEvent(
        @NotNull
        UUID eventId,
        @NotNull
        UUID orderId,
        @NotNull
        UUID memberId,
        @Positive
        @Max(OrderEvent.MAX_SAFE_INTEGER)
        long orderSequence,
        @NotNull
        Instant occurredAt,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String correlationId,
        @NotNull
        @Valid
        Payload payload
) {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;

    public OrderEvent(UUID eventId, UUID orderId, UUID memberId, long orderSequence, Instant occurredAt,
            String correlationId, Payload payload) {
        this.eventId = eventId;
        this.orderId = orderId;
        this.memberId = memberId;
        this.orderSequence = orderSequence;
        this.occurredAt = occurredAt;
        this.correlationId = correlationId;
        this.payload = payload;
        DomainValidator.validate(this);
        require(eventId.version() == 7 && eventId.variant() == 2, "新規eventIdはUUIDv7");
        int year = occurredAt.atOffset(ZoneOffset.UTC).getYear();
        require(year >= 1 && year <= 9999, "occurredAtの範囲外");
        require((orderSequence == 1) == (payload instanceof Accepted), "注文成立はsequence=1");
        require(!(payload instanceof Cancelled || payload instanceof Shipped) || orderSequence == 2,
                "単一出荷・注文取消はsequence=2");
        require(!(payload instanceof Refunded) || orderSequence >= 3, "返品は出荷後に発行する");
    }

    /**
     * 成立TXで確認した注文の固定値から生成する。
     */
    public static OrderEvent accepted(UUID eventId, String correlationId, Order order) {
        require(order != null && order.state() == OrderStatus.ACCEPTED, "注文成立状態の不整合");
        return new OrderEvent(eventId, order.id(), order.memberId(), 1, order.acceptedAt(), correlationId,
                new Accepted(order.checkoutId(), order.pointReservationId(), order.pointTotal()));
    }

    /**
     * 取消補償完了TXの注文から生成する。取消操作IDは確定済みの操作から受け取る。
     */
    public static OrderEvent cancelled(UUID eventId, String correlationId, Order order, String cancellationId) {
        require(order != null && order.state() == OrderStatus.CANCELLED, "注文取消状態の不整合");
        return new OrderEvent(eventId, order.id(), order.memberId(), 2, order.lastTradeCompletedAt(), correlationId,
                new Cancelled(cancellationId, order.pointReservationId(), order.pointTotal()));
    }

    /**
     * 出荷確定TXの注文と出荷から、確定税と配賦済み明細をそのまま採用する。
     */
    public static OrderEvent shipped(UUID eventId, String correlationId, Order order, Shipment shipment) {
        require(shipment != null, "出荷状態の不整合");
        shipment.validateConfirmedOrder(order);
        List<ShipmentLine> lines = shipment.lines().stream().map(OrderEvent::shipmentLine).toList();
        Amounts amounts = new Amounts(Math.addExact(shipment.productGrossAmount(), shipment.shippingAmount()),
                shipment.discountAmount(), shipment.chargeAmount(), shipment.taxAmount(), shipment.netAmount());
        return new OrderEvent(eventId, order.id(), order.memberId(), 2, shipment.shippedAt(), correlationId,
                new Shipped(shipment.id(), order.pointReservationId(), amounts, shipment.earnedPoints(),
                        shipment.earnRuleVersion(), lines));
    }

    private static ShipmentLine shipmentLine(com.netakiryosuke.ec.domain.entity.ShipmentLine line) {
        OrderLine source = line.sourceOrderLine();
        ProductReference product = line.isShipping() ? null
                : new ProductReference(source.skuId(), source.skuName(), source.commonCategoryId(),
                        source.categoryName());
        return new ShipmentLine(line.lineId(), line.isShipping() ? LineType.SHIPPING : LineType.PRODUCT,
                product, line.quantity(), new Amounts(line.grossAmount(), line.discountAmount(), line.chargeAmount(),
                        line.taxAmount(), line.netAmount()), line.allocation().taxableLine().taxRateBps(),
                line.discountAmount(), line.earnedPoints());
    }

    @Override
    public String toString() {
        return "OrderEvent[redacted]";
    }

    public String eventType() {
        return switch (payload) {
            case Accepted accepted -> "OrderAccepted";
            case Cancelled cancelled -> "OrderCancelled";
            case Shipped shipped -> "OrderShipped";
            case Refunded refunded -> "ReturnRefunded";
        };
    }

    public String businessKey() {
        return switch (payload) {
            case Accepted accepted -> "orderaccepted:" + orderId;
            case Cancelled cancelled -> "ordercancelled:" + orderId;
            case Shipped shipped -> "ordershipped:" + shipped.shipmentId();
            case Refunded refunded -> "returnrefunded:" + refunded.returnId();
        };
    }

    public sealed interface Payload permits Accepted, Cancelled, Shipped, Refunded {
    }

    public record Accepted(
            @NotNull
            UUID checkoutId,
            UUID pointReservationId,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long reservedPoints
    ) implements Payload {
        public Accepted(UUID checkoutId, UUID pointReservationId, long reservedPoints) {
            this.checkoutId = checkoutId;
            this.pointReservationId = pointReservationId;
            this.reservedPoints = reservedPoints;
            DomainValidator.validate(this);
            validateReservation(pointReservationId, reservedPoints);
        }
    }

    public record Cancelled(
            @NotNull
            @CodePointLength(min = 1, max = 200)
            String cancellationId,
            UUID pointReservationId,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long reservedPoints
    ) implements Payload {
        public Cancelled(String cancellationId, UUID pointReservationId, long reservedPoints) {
            this.cancellationId = cancellationId;
            this.pointReservationId = pointReservationId;
            this.reservedPoints = reservedPoints;
            DomainValidator.validate(this);
            validateReservation(pointReservationId, reservedPoints);
        }
    }

    public record Shipped(
            @NotNull
            UUID shipmentId,
            UUID pointReservationId,
            @NotNull
            @Valid
            Amounts amounts,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long earnedPoints,
            @NotNull
            @CodePointLength(min = 1, max = 200)
            String earnRuleVersion,
            @NotEmpty
            @Valid
            List<ShipmentLine> lines
    ) implements Payload {
        public Shipped(UUID shipmentId, UUID pointReservationId, Amounts amounts, long earnedPoints,
                String earnRuleVersion, List<ShipmentLine> lines) {
            this.shipmentId = shipmentId;
            this.pointReservationId = pointReservationId;
            this.amounts = amounts;
            this.earnedPoints = earnedPoints;
            this.earnRuleVersion = earnRuleVersion;
            this.lines = lines == null ? null : List.copyOf(lines);
            DomainValidator.validate(this);
            validateReservation(pointReservationId, amounts.pointDiscountAmount());
            Set<UUID> lineIds = new HashSet<>();
            Amounts total = Amounts.zero();
            long totalEarned = 0;
            for (ShipmentLine line : this.lines) {
                require(lineIds.add(line.lineId()), "出荷行ID重複");
                total = total.plus(line.amounts());
                totalEarned = add(totalEarned, line.earnedPoints());
            }
            require(Objects.equals(amounts, total) && earnedPoints == totalEarned, "出荷合計不一致");
        }
    }

    public record Refunded(
            @NotNull
            UUID returnId,
            @NotNull
            UUID originalShipmentId,
            @NotNull
            @Valid
            Amounts amounts,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long usedPointsReturned,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long earnedPointsRevoked,
            @NotEmpty
            @Valid
            List<RefundLine> lines
    ) implements Payload {
        public Refunded(UUID returnId, UUID originalShipmentId, Amounts amounts, long usedPointsReturned,
                long earnedPointsRevoked, List<RefundLine> lines) {
            this.returnId = returnId;
            this.originalShipmentId = originalShipmentId;
            this.amounts = amounts;
            this.usedPointsReturned = usedPointsReturned;
            this.earnedPointsRevoked = earnedPointsRevoked;
            this.lines = lines == null ? null : List.copyOf(lines);
            DomainValidator.validate(this);
            require(usedPointsReturned == amounts.pointDiscountAmount(), "返還ポイントと値引が不一致");
            Set<UUID> originalLineIds = new HashSet<>();
            Amounts total = Amounts.zero();
            long totalUsedReturned = 0;
            long totalEarnedRevoked = 0;
            for (RefundLine line : this.lines) {
                require(originalLineIds.add(line.originalLineId()), "元出荷行ID重複");
                total = total.plus(line.amounts());
                totalUsedReturned = add(totalUsedReturned, line.usedPointsReturned());
                totalEarnedRevoked = add(totalEarnedRevoked, line.earnedPointsRevoked());
            }
            require(Objects.equals(amounts, total) && usedPointsReturned == totalUsedReturned
                    && earnedPointsRevoked == totalEarnedRevoked, "返品合計不一致");
        }
    }

    public enum LineType { PRODUCT, SHIPPING }

    public record ProductReference(
            @NotNull
            UUID skuId,
            @NotNull
            @CodePointLength(min = 1, max = 200)
            String skuName,
            @NotNull
            UUID commonCategoryId,
            @NotNull
            @CodePointLength(min = 1, max = 200)
            String categoryName
    ) {
        public ProductReference(UUID skuId, String skuName, UUID commonCategoryId, String categoryName) {
            this.skuId = skuId;
            this.skuName = skuName;
            this.commonCategoryId = commonCategoryId;
            this.categoryName = categoryName;
            DomainValidator.validate(this);
        }
    }

    public record ShipmentLine(
            @NotNull
            UUID lineId,
            @NotNull
            LineType lineType,
            @Valid
            ProductReference product,
            @Positive
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long quantity,
            @NotNull
            @Valid
            Amounts amounts,
            @PositiveOrZero
            @Max(10000)
            int taxRateBasisPoints,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long usedPoints,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long earnedPoints
    ) {
        public ShipmentLine(UUID lineId, LineType lineType, ProductReference product, long quantity,
                Amounts amounts, int taxRateBasisPoints, long usedPoints, long earnedPoints) {
            this.lineId = lineId;
            this.lineType = lineType;
            this.product = product;
            this.quantity = quantity;
            this.amounts = amounts;
            this.taxRateBasisPoints = taxRateBasisPoints;
            this.usedPoints = usedPoints;
            this.earnedPoints = earnedPoints;
            DomainValidator.validate(this);
            require(usedPoints == amounts.pointDiscountAmount(), "使用ポイントと値引が不一致");
            require((lineType == LineType.PRODUCT) == (product != null), "商品参照の不整合");
            require(lineType != LineType.SHIPPING || (quantity == 1 && usedPoints == 0 && earnedPoints == 0),
                    "送料行の数量・ポイント不整合");
        }
    }

    public record RefundLine(
            @NotNull
            UUID originalLineId,
            @NotNull
            LineType lineType,
            @Positive
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long quantity,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long resellableQuantity,
            @NotNull
            @Valid
            Amounts amounts,
            @PositiveOrZero
            @Max(10000)
            int taxRateBasisPoints,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long usedPointsReturned,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long earnedPointsRevoked
    ) {
        public RefundLine(UUID originalLineId, LineType lineType, long quantity, long resellableQuantity,
                Amounts amounts, int taxRateBasisPoints, long usedPointsReturned, long earnedPointsRevoked) {
            this.originalLineId = originalLineId;
            this.lineType = lineType;
            this.quantity = quantity;
            this.resellableQuantity = resellableQuantity;
            this.amounts = amounts;
            this.taxRateBasisPoints = taxRateBasisPoints;
            this.usedPointsReturned = usedPointsReturned;
            this.earnedPointsRevoked = earnedPointsRevoked;
            DomainValidator.validate(this);
            require(resellableQuantity <= quantity, "再販可数量が返品数量を超過");
            require(usedPointsReturned == amounts.pointDiscountAmount(), "返還ポイントと値引が不一致");
            require(lineType != LineType.SHIPPING || (quantity == 1 && resellableQuantity == 0
                    && usedPointsReturned == 0 && earnedPointsRevoked == 0), "送料返品行の不整合");
        }
    }

    public record Amounts(
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long grossAmount,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long pointDiscountAmount,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long chargeAmount,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long taxAmount,
            @PositiveOrZero
            @Max(OrderEvent.MAX_SAFE_INTEGER)
            long netSalesAmount
    ) {
        public Amounts(long grossAmount, long pointDiscountAmount, long chargeAmount, long taxAmount,
                long netSalesAmount) {
            this.grossAmount = grossAmount;
            this.pointDiscountAmount = pointDiscountAmount;
            this.chargeAmount = chargeAmount;
            this.taxAmount = taxAmount;
            this.netSalesAmount = netSalesAmount;
            DomainValidator.validate(this);
            require(pointDiscountAmount <= grossAmount && grossAmount - pointDiscountAmount == chargeAmount,
                    "値引・請求額の不整合");
            require(taxAmount <= chargeAmount && chargeAmount - taxAmount == netSalesAmount,
                    "税額・税抜額の不整合");
        }

        private static Amounts zero() {
            return new Amounts(0, 0, 0, 0, 0);
        }

        private Amounts plus(Amounts other) {
            return new Amounts(add(grossAmount, other.grossAmount),
                    add(pointDiscountAmount, other.pointDiscountAmount), add(chargeAmount, other.chargeAmount),
                    add(taxAmount, other.taxAmount), add(netSalesAmount, other.netSalesAmount));
        }
    }

    private static void validateReservation(UUID pointReservationId, long points) {
        require((pointReservationId == null) == (points == 0), "ポイント予約参照と使用量の不整合");
    }

    private static long add(long left, long right) {
        long total = Math.addExact(left, right);
        require(total >= 0 && total <= MAX_SAFE_INTEGER, "合計が安全整数の範囲外");
        return total;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
