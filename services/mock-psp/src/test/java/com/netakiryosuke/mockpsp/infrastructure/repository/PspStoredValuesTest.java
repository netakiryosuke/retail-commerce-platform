package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PspStoredValuesTest {
    @Test
    @DisplayName("永続列の列挙値不正は拒否値を例外メッセージに含めない")
    void redactsInvalidEnumValue() {
        // Given
        String invalidValue = "private-fixture-value";

        // When・Then
        Assertions.assertThat(PspStoredValues.enumValue(MockInstrumentCode.class, "MOCK_DECLINE"))
                .isEqualTo(MockInstrumentCode.MOCK_DECLINE);
        Assertions.assertThatThrownBy(() -> PspStoredValues.enumValue(MockInstrumentCode.class, invalidValue))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid persisted PSP enum").hasNoCause();
    }

    @Test
    @DisplayName("永続IDは正本UUIDを保持し不正な値を例外メッセージに含めない")
    void redactsInvalidIdentifier() {
        // Given
        UUID existing = UUID.fromString("11111111-1111-4111-8111-111111111111");
        String invalidValue = "private-fixture-reference";

        // When・Then
        Assertions.assertThat(PspStoredValues.uuid(existing.toString())).isEqualTo(existing);
        Assertions.assertThatThrownBy(() -> PspStoredValues.uuid(invalidValue))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid persisted PSP identifier").hasNoCause();
    }
}
