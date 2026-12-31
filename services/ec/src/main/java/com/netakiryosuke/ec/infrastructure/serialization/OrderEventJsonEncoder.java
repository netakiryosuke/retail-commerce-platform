package com.netakiryosuke.ec.infrastructure.serialization;

import com.netakiryosuke.ec.domain.event.OrderEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

public final class OrderEventJsonEncoder {
    private final JsonMapper jsonMapper;

    public OrderEventJsonEncoder() {
        this.jsonMapper = JsonMapper.builder().build();
    }

    public String encode(OrderEvent event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("schemaVersion", 1);
        envelope.put("eventId", event.eventId().toString());
        envelope.put("eventType", event.eventType());
        envelope.put("source", "ec");
        envelope.put("orderId", event.orderId().toString());
        envelope.put("memberId", event.memberId().toString());
        envelope.put("orderSequence", event.orderSequence());
        envelope.put("occurredAt", event.occurredAt().toString());
        envelope.put("businessKey", event.businessKey());
        envelope.put("correlationId", event.correlationId());
        envelope.put("payload", payload(event.payload()));
        return jsonMapper.writeValueAsString(envelope);
    }

    private Map<String, Object> payload(OrderEvent.Payload payload) {
        Map<String, Object> result = new LinkedHashMap<>();
        switch (payload) {
            case OrderEvent.Accepted accepted -> {
                result.put("checkoutId", accepted.checkoutId().toString());
                result.put("pointReservationId", accepted.pointReservationId() == null ? null : accepted.pointReservationId().toString());
                result.put("reservedPoints", accepted.reservedPoints());
            }
            case OrderEvent.Cancelled cancelled -> {
                result.put("cancellationId", cancelled.cancellationId());
                result.put("pointReservationId", cancelled.pointReservationId() == null ? null : cancelled.pointReservationId().toString());
                result.put("reservedPoints", cancelled.reservedPoints());
            }
            case OrderEvent.Shipped shipped -> {
                result.put("shipmentId", shipped.shipmentId().toString());
                result.put("currency", "JPY");
                result.put("pointReservationId", shipped.pointReservationId() == null ? null : shipped.pointReservationId().toString());
                addAmounts(result, shipped.amounts());
                result.put("earnedPoints", shipped.earnedPoints());
                result.put("earnRuleVersion", shipped.earnRuleVersion());
                result.put("lines", shipped.lines().stream().map(this::shipmentLine).toList());
            }
            case OrderEvent.Refunded refunded -> {
                result.put("returnId", refunded.returnId().toString());
                result.put("originalShipmentId", refunded.originalShipmentId().toString());
                result.put("currency", "JPY");
                addAmounts(result, refunded.amounts());
                result.put("usedPointsReturned", refunded.usedPointsReturned());
                result.put("earnedPointsRevoked", refunded.earnedPointsRevoked());
                result.put("lines", refunded.lines().stream().map(this::refundLine).toList());
            }
        }
        return result;
    }

    private Map<String, Object> shipmentLine(OrderEvent.ShipmentLine line) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lineId", line.lineId().toString());
        result.put("lineType", line.lineType().name());
        if (line.product() != null) {
            result.put("skuId", line.product().skuId().toString());
            result.put("skuName", line.product().skuName());
            result.put("commonCategoryId", line.product().commonCategoryId().toString());
            result.put("categoryName", line.product().categoryName());
        }
        result.put("quantity", line.quantity());
        addAmounts(result, line.amounts());
        result.put("taxRateBasisPoints", line.taxRateBasisPoints());
        result.put("usedPoints", line.usedPoints());
        result.put("earnedPoints", line.earnedPoints());
        return result;
    }

    private Map<String, Object> refundLine(OrderEvent.RefundLine line) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("originalLineId", line.originalLineId().toString());
        result.put("lineType", line.lineType().name());
        result.put("quantity", line.quantity());
        result.put("resellableQuantity", line.resellableQuantity());
        addAmounts(result, line.amounts());
        result.put("taxRateBasisPoints", line.taxRateBasisPoints());
        result.put("usedPointsReturned", line.usedPointsReturned());
        result.put("earnedPointsRevoked", line.earnedPointsRevoked());
        return result;
    }

    private void addAmounts(Map<String, Object> result, OrderEvent.Amounts amounts) {
        result.put("grossAmount", amounts.grossAmount());
        result.put("pointDiscountAmount", amounts.pointDiscountAmount());
        result.put("chargeAmount", amounts.chargeAmount());
        result.put("taxAmount", amounts.taxAmount());
        result.put("netSalesAmount", amounts.netSalesAmount());
    }
}
