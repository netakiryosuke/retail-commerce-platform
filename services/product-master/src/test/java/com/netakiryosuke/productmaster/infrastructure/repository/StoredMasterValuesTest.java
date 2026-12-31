package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StoredMasterValuesTest {
    @Test
    @DisplayName("保存済みenumを復元し、不正値を例外メッセージに含めない")
    void mapsEnumsWithoutLeakingInvalidStoredValues() {
        // Given
        String invalidValue = "invalid-private-value";

        // When・Then
        Assertions.assertThat(StoredMasterValues.status("ACTIVE")).isEqualTo(MasterStatus.ACTIVE);
        Assertions.assertThat(StoredMasterValues.status("RETIRED")).isEqualTo(MasterStatus.RETIRED);
        Assertions.assertThat(StoredMasterValues.priceType("INCLUSIVE")).isEqualTo(StandardPriceType.INCLUSIVE);
        Assertions.assertThat(StoredMasterValues.priceType("EXCLUSIVE")).isEqualTo(StandardPriceType.EXCLUSIVE);
        Assertions.assertThatThrownBy(() -> StoredMasterValues.status(invalidValue))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(invalidValue);
        Assertions.assertThatThrownBy(() -> StoredMasterValues.priceType(invalidValue))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(invalidValue);
    }
}
