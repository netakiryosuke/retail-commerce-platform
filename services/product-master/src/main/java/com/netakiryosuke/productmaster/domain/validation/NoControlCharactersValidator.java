package com.netakiryosuke.productmaster.domain.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public final class NoControlCharactersValidator implements ConstraintValidator<NoControlCharacters, String> {
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return value == null || value.codePoints()
                .noneMatch(codePoint -> Character.getType(codePoint) == Character.CONTROL);
    }
}
