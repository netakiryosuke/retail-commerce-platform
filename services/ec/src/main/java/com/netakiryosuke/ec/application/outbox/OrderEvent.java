package com.netakiryosuke.ec.application.outbox;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

// 業務集約そのものではなく、承認済みv1の発行契約。業務結果のロック・確定と元取引照合は呼出元が担う。
public record OrderEvent(
        UUID eventId,
        UUID orderId,
        UUID memberId,
        long orderSequence,
        Instant occurredAt,
        String correlationId,
        Payload payload
) {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;

    public OrderEvent {
        Objects.requireNonNull(eventId, "eventId");
        require(eventId.version() == 7 && eventId.variant() == 2, "新規eventIdはUUIDv7");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(memberId, "memberId");
        positive(orderSequence);
        Objects.requireNonNull(occurredAt, "occurredAt");
        int year = occurredAt.atOffset(ZoneOffset.UTC).getYear();
        require(year >= 1 && year <= 9999, "occurredAtの範囲外");
        opaque(correlationId);
        Objects.requireNonNull(payload, "payload");
        require((orderSequence == 1) == (payload instanceof Accepted), "注文成立はsequence=1");
        require(!(payload instanceof Cancelled || payload instanceof Shipped) || orderSequence == 2,
                "単一出荷・注文取消はsequence=2");
        require(!(payload instanceof Refunded) || orderSequence >= 3, "返品は出荷後に発行する");
    }

    public String eventType() {
        return switch (payload) {
            case Accepted accepted -> "OrderAccepted";
            case Cancelled cancelled -> "OrderCancelled";
            case Shipped shipped -> "OrderShipped";
            case Refunded refunded -> "ReturnRefunded";
        };
    }

    // wire上のbusinessKeyは不透明なまま。ECの新規発行では正本の操作IDから固定キーを作る。
    // 同一注文に複数の金融返品があるため、返品では注文IDでなくreturnIdを使用する。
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
            UUID checkoutId,
            UUID pointReservationId,
            long reservedPoints
    ) implements Payload {
        public Accepted {
            Objects.requireNonNull(checkoutId, "checkoutId");
            validateReservation(pointReservationId, reservedPoints);
        }
    }

    // cancellationIdは永続化済み取消操作の不透明な識別子。ここで新規採番しない。
    public record Cancelled(
            String cancellationId,
            UUID pointReservationId,
            long reservedPoints
    ) implements Payload {
        public Cancelled {
            opaque(cancellationId);
            validateReservation(pointReservationId, reservedPoints);
        }
    }

    public record Shipped(
            UUID shipmentId,
            UUID pointReservationId,
            Amounts amounts,
            long earnedPoints,
            String earnRuleVersion,
            List<ShipmentLine> lines
    ) implements Payload {
        public Shipped {
            Objects.requireNonNull(shipmentId, "shipmentId");
            Objects.requireNonNull(amounts, "amounts");
            validateReservation(pointReservationId, amounts.pointDiscountAmount());
            nonnegative(earnedPoints);
            opaque(earnRuleVersion);
            lines = List.copyOf(lines);
            require(!lines.isEmpty(), "出荷行が必要");
            Set<UUID> lineIds = new HashSet<>();
            Amounts total = Amounts.zero();
            long totalEarned = 0;
            for (ShipmentLine line : lines) {
                require(lineIds.add(line.lineId()), "出荷行ID重複");
                total = total.plus(line.amounts());
                totalEarned = add(totalEarned, line.earnedPoints());
            }
            require(amounts.equals(total) && earnedPoints == totalEarned, "出荷合計不一致");
        }
    }

    public record Refunded(
            UUID returnId,
            UUID originalShipmentId,
            Amounts amounts,
            long usedPointsReturned,
            long earnedPointsRevoked,
            List<RefundLine> lines
    ) implements Payload {
        public Refunded {
            Objects.requireNonNull(returnId, "returnId");
            Objects.requireNonNull(originalShipmentId, "originalShipmentId");
            Objects.requireNonNull(amounts, "amounts");
            nonnegative(usedPointsReturned);
            nonnegative(earnedPointsRevoked);
            require(usedPointsReturned == amounts.pointDiscountAmount(), "返還ポイントと値引が不一致");
            lines = List.copyOf(lines);
            require(!lines.isEmpty(), "返品行が必要");
            Set<UUID> originalLineIds = new HashSet<>();
            Amounts total = Amounts.zero();
            long totalUsedReturned = 0;
            long totalEarnedRevoked = 0;
            for (RefundLine line : lines) {
                require(originalLineIds.add(line.originalLineId()), "元出荷行ID重複");
                total = total.plus(line.amounts());
                totalUsedReturned = add(totalUsedReturned, line.usedPointsReturned());
                totalEarnedRevoked = add(totalEarnedRevoked, line.earnedPointsRevoked());
            }
            require(amounts.equals(total) && usedPointsReturned == totalUsedReturned
                    && earnedPointsRevoked == totalEarnedRevoked, "返品合計不一致");
        }
    }

    public enum LineType { PRODUCT, SHIPPING }

    // マスタの確定済み商品参照・名称のみ。配送先、顧客名、原価、カード情報のフィールドは作らない。
    public record ProductReference(
            UUID skuId,
            String skuName,
            UUID commonCategoryId,
            String categoryName
    ) {
        public ProductReference {
            Objects.requireNonNull(skuId, "skuId");
            opaque(skuName);
            Objects.requireNonNull(commonCategoryId, "commonCategoryId");
            opaque(categoryName);
        }
    }

    public record ShipmentLine(
            UUID lineId,
            LineType lineType,
            ProductReference product,
            long quantity,
            Amounts amounts,
            int taxRateBasisPoints,
            long usedPoints,
            long earnedPoints
    ) {
        public ShipmentLine {
            Objects.requireNonNull(lineId, "lineId");
            Objects.requireNonNull(lineType, "lineType");
            positive(quantity);
            Objects.requireNonNull(amounts, "amounts");
            taxRate(taxRateBasisPoints);
            nonnegative(usedPoints);
            nonnegative(earnedPoints);
            require(usedPoints == amounts.pointDiscountAmount(), "使用ポイントと値引が不一致");
            require((lineType == LineType.PRODUCT) == (product != null), "商品参照の不整合");
            require(lineType != LineType.SHIPPING || (quantity == 1 && usedPoints == 0 && earnedPoints == 0),
                    "送料行の数量・ポイント不整合");
        }
    }

    public record RefundLine(
            UUID originalLineId,
            LineType lineType,
            long quantity,
            long resellableQuantity,
            Amounts amounts,
            int taxRateBasisPoints,
            long usedPointsReturned,
            long earnedPointsRevoked
    ) {
        public RefundLine {
            Objects.requireNonNull(originalLineId, "originalLineId");
            Objects.requireNonNull(lineType, "lineType");
            positive(quantity);
            nonnegative(resellableQuantity);
            require(resellableQuantity <= quantity, "再販可数量が返品数量を超過");
            Objects.requireNonNull(amounts, "amounts");
            taxRate(taxRateBasisPoints);
            nonnegative(usedPointsReturned);
            nonnegative(earnedPointsRevoked);
            require(usedPointsReturned == amounts.pointDiscountAmount(), "返還ポイントと値引が不一致");
            require(lineType != LineType.SHIPPING || (quantity == 1 && resellableQuantity == 0
                    && usedPointsReturned == 0 && earnedPointsRevoked == 0), "送料返品行の不整合");
        }
    }

    public record Amounts(
            long grossAmount,
            long pointDiscountAmount,
            long chargeAmount,
            long taxAmount,
            long netSalesAmount
    ) {
        public Amounts {
            nonnegative(grossAmount);
            nonnegative(pointDiscountAmount);
            nonnegative(chargeAmount);
            nonnegative(taxAmount);
            nonnegative(netSalesAmount);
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
        nonnegative(points);
        require((pointReservationId == null) == (points == 0), "ポイント予約参照と使用量の不整合");
    }

    private static void positive(long value) {
        require(value > 0 && value <= MAX_SAFE_INTEGER, "正整数の範囲外");
    }

    private static void nonnegative(long value) {
        require(value >= 0 && value <= MAX_SAFE_INTEGER, "非負整数の範囲外");
    }

    private static long add(long left, long right) {
        long total = Math.addExact(left, right);
        nonnegative(total);
        return total;
    }

    private static void taxRate(int value) {
        require(value >= 0 && value <= 10000, "税率の範囲外");
    }

    // 文字数はUnicode codepoint。契約上不透明な値をtrim・正規化しない。
    private static void opaque(String value) {
        Objects.requireNonNull(value, "必須文字列");
        int length = value.codePointCount(0, value.length());
        require(length >= 1 && length <= 200, "文字列の範囲外");
        require(value.codePoints().noneMatch(codePoint -> codePoint == 0
                || (codePoint >= 0xD800 && codePoint <= 0xDFFF)), "保存できない文字");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
