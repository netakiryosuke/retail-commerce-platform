package com.netakiryosuke.productmaster.domain.validation;

import com.netakiryosuke.productmaster.test.support.ControlCharacterTestValues;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NoControlCharactersValidatorTest {
    private final NoControlCharactersValidator validator = new NoControlCharactersValidator();

    @Test
    @DisplayName("Cc65文字の先頭・途中・末尾を全て拒否する")
    void rejectsAllControlCharacters() {
        // Given
        List<String> controls = ControlCharacterTestValues.controls();
        List<String> values = ControlCharacterTestValues.controlsAtAllPositions();

        // When・Then
        Assertions.assertThat(controls).hasSize(65);
        Assertions.assertThat(values).hasSize(195);
        for (String control : controls) {
            Assertions.assertThat(validator.isValid(control, null)).isFalse();
        }
        for (String value : values) {
            Assertions.assertThat(validator.isValid(value, null)).isFalse();
        }
    }

    @Test
    @DisplayName("Cc以外のUnicodeや空値は他の制約に任せる")
    void acceptsNonControlCharactersAndNull() {
        // Given
        List<String> values = ControlCharacterTestValues.permittedValues();

        // When・Then
        Assertions.assertThat(validator.isValid(null, null)).isTrue();
        Assertions.assertThat(validator.isValid("", null)).isTrue();
        Assertions.assertThat(validator.isValid(" ", null)).isTrue();
        for (String value : values) {
            Assertions.assertThat(validator.isValid(value, null)).isTrue();
        }
    }
}
