package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.ShipmentLine;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import com.netakiryosuke.ec.test.support.ShipmentFixtures;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentSettlementDomainServiceTest {
    private final ShipmentSettlementDomainService settlement =
            new ShipmentSettlementDomainService(new ShipmentTaxDomainService());

    @Test
    @DisplayName("送料は税対象だがポイント付与対象外")
    void shippingTaxIsNotEarned() {
        // Given
        Order order = ShipmentFixtures.order(108, 10, 110);
        var product = new ShipmentTaxableLine(ShipmentFixtures.id(21), 98, 100);
        var shipping = new ShipmentTaxableLine(ShipmentFixtures.id(22), 110, 1000);
        // When
        var lines = settlement.settle(ShipmentFixtures.id(20), order,
                Map.of(order.lines().getFirst().lineId(), product), shipping, "rule", 100, 1);
        // Then
        Assertions.assertThat(lines).extracting(ShipmentLine::taxAmount).containsExactly(0L, 10L);
        Assertions.assertThat(lines).extracting(ShipmentLine::earnedPoints).containsExactly(0L, 0L);
        Assertions.assertThat(lines).extracting(ShipmentLine::chargeAmount).containsExactly(98L, 110L);
    }

    @Test
    @DisplayName("送料の欠損と確定注文額・採用版の変更を拒否する")
    void rejectsInvalidSettlementInput() {
        // Given
        Order order = ShipmentFixtures.order(108, 10, 110);
        var product = new ShipmentTaxableLine(ShipmentFixtures.id(21), 98, 100);
        var shipping = new ShipmentTaxableLine(ShipmentFixtures.id(22), 110, 1000);
        var input = Map.of(order.lines().getFirst().lineId(), product);
        // When/Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> settlement.settle(ShipmentFixtures.id(20),
                order, input, null, "rule", 100, 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> settlement.settle(ShipmentFixtures.id(20),
                order, input, shipping, "other", 100, 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> settlement.settle(ShipmentFixtures.id(20),
                order, Map.of(order.lines().getFirst().lineId(),
                        new ShipmentTaxableLine(ShipmentFixtures.id(21), 99, 100)), shipping, "rule", 100, 1));
    }
}
