package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.InspectedOrderReturnLine;
import com.netakiryosuke.ec.domain.valueobject.ReturnAllocation;
import com.netakiryosuke.ec.domain.valueobject.ReturnAllocationSource;
import com.netakiryosuke.ec.domain.valueobject.ReturnQuantityAvailability;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderReturnLineTest {
    private static final UUID RETURN_ID = UUID.randomUUID();
    private static final UUID SHIPMENT_ID = UUID.randomUUID();
    private static final UUID ORIGINAL_LINE_ID = UUID.randomUUID();

    @Test
    @DisplayName("確保可能数量と受領数量を超えた承認・再販を拒否する")
    void rejectsExcessQuantity() {
        // Given
        OrderReturnLine requested = requested();
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                OrderReturnLine.request(RETURN_ID, UUID.randomUUID(), SHIPMENT_ID, ORIGINAL_LINE_ID, 4,
                        new ReturnQuantityAvailability(5, 1, 1)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> requested.inspect(new InspectedOrderReturnLine(ORIGINAL_LINE_ID, 4, 2, 1, "CHECKED")));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new InspectedOrderReturnLine(ORIGINAL_LINE_ID, 2, 3, 1, "CHECKED"));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new InspectedOrderReturnLine(ORIGINAL_LINE_ID, 2, 1, 2, "CHECKED"));
    }

    @Test
    @DisplayName("未確定の配賦はnull、元の固定通番で確定し再配賦できない")
    void freezesAllocation() {
        // Given
        OrderReturnLine inspected = requested().inspect(new InspectedOrderReturnLine(ORIGINAL_LINE_ID, 2, 1, 1, "CHECKED"));
        ReturnAllocation original = new ReturnAllocation(300, 3, 297, 27, 270, 3, 3);
        ReturnAllocation remaining = new ReturnAllocation(200, 2, 198, 18, 180, 2, 2);
        ReturnAllocation unit = new ReturnAllocation(100, 1, 99, 9, 90, 1, 1);
        // When
        OrderReturnLine allocated = inspected.allocate(new ReturnAllocationSource(SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, remaining));
        // Then
        Assertions.assertThat(inspected.allocation()).isNull();
        Assertions.assertThat(allocated.firstUnitOrdinal()).isEqualTo(2L);
        Assertions.assertThat(allocated.allocation()).isEqualTo(unit);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(() -> allocated.allocate(new ReturnAllocationSource(SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, remaining)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnAllocationSource(SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 2, original, new ReturnAllocation(99, 1, 98, 8, 90, 1, 1)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnAllocationSource(SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, new ReturnAllocation(200, 2, 198, 18, 180, 2, 0)));
    }

    private OrderReturnLine requested() {
        return OrderReturnLine.request(RETURN_ID, UUID.randomUUID(), SHIPMENT_ID, ORIGINAL_LINE_ID, 3,
                new ReturnQuantityAvailability(5, 1, 1));
    }
}
