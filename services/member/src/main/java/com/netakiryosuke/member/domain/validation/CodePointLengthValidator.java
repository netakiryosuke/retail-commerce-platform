package com.netakiryosuke.member.domain.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public final class CodePointLengthValidator implements ConstraintValidator<CodePointLength, String> {
    private int max;

    @Override
    public void initialize(CodePointLength constraint) {
        max = constraint.max();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        // PostgreSQL UTF-8 はNULと孤立サロゲートを格納できない。正しいサロゲート対は1文字として扱う。
        return value.codePointCount(0, value.length()) <= max
                && value.codePoints().noneMatch(codePoint -> codePoint == 0
                || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE));
    }
}
