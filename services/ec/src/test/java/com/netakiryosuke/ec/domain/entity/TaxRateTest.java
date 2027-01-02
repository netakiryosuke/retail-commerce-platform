package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.SalesForm;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaxRateTest {
    @Test
    @DisplayName("不正税率や逆転した期間はレプリカ復元時にも拒否する")
    void rejectsInvalidRates() {
        // Given
        UUID rateId = UUID.randomUUID();
        UUID classificationId = UUID.randomUUID();
        Instant updatedAt = Instant.parse("2027-01-01T00:00:00Z");
        LocalDate from = LocalDate.of(2027, 1, 1);

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TaxRate(rateId, classificationId,
                SalesForm.DELIVERY, 10001, from, null, 0, updatedAt));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TaxRate(rateId, classificationId,
                SalesForm.DELIVERY, -1, from, null, 0, updatedAt));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TaxRate(rateId, classificationId,
                SalesForm.DELIVERY, 100, from, from, 0, updatedAt));
    }
}
