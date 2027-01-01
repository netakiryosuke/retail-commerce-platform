package com.netakiryosuke.ec.domain.valueobject;

import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentLineTaxTest {
    @Test
    @DisplayName("配賦税額が整数部と正の端数切上げのどちらでも税抜額と請求額が一致する")
    void retainsAllocatedTax() {
        // Given
        ShipmentTaxableLine taxableLine = new ShipmentTaxableLine(UUID.randomUUID(), 100, 100);

        // When・Then
        Assertions.assertThat(new ShipmentLineTax(taxableLine, 0).netAmount()).isEqualTo(100);
        Assertions.assertThat(new ShipmentLineTax(taxableLine, 1).netAmount()).isEqualTo(99);
    }

    @Test
    @DisplayName("明細の理論税額から乖離する配賦や端数のない明細への加算を拒否する")
    void rejectsImpossibleAllocation() {
        // Given
        ShipmentTaxableLine fractional = new ShipmentTaxableLine(UUID.randomUUID(), 100, 100);
        ShipmentTaxableLine integral = new ShipmentTaxableLine(UUID.randomUUID(), 110, 1000);

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ShipmentLineTax(fractional, -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ShipmentLineTax(fractional, 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ShipmentLineTax(integral, 9));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ShipmentLineTax(integral, 11));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ShipmentLineTax(null, 0));
    }
}
