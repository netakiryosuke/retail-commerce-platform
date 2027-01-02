package com.netakiryosuke.ec.test.support;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ShipmentFixtures {
    private ShipmentFixtures() {
    }

    public static Order order(long gross, long usedPoints, long shipping) {
        UUID orderId = id(1);
        OrderLine line = new OrderLine(orderId, id(2), id(3), id(4), id(5), "分類", "商品", 1,
                gross, PriceType.INCLUSIVE, id(6), 800, true, true, "rule", gross, usedPoints,
                usedPoints, gross - usedPoints);
        long charge = gross - usedPoints + shipping;
        Order order = Order.accept(orderId, "order", id(7), id(8), id(9), gross, charge, usedPoints, shipping,
                usedPoints, "rule", charge == 0 ? null : id(10), id(11), usedPoints == 0 ? null : id(12),
                Instant.parse("2027-01-01T00:00:00Z"), List.of(line));
        return order.prepareShipment(0).beginShipment(1);
    }

    public static UUID id(int suffix) {
        return UUID.fromString("01932b00-0000-7000-8000-%012d".formatted(suffix));
    }
}
