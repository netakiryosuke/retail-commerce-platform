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
        // OpenAPI と PostgreSQL の文字数基準に揃えるため、UTF-16 単位を数える @Size は使わない。
        // PostgreSQL UTF-8 では NUL と孤立サロゲートを保存できない。
        return value.codePointCount(0, value.length()) <= max
                && value.codePoints().noneMatch(codePoint -> codePoint == 0
                || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE));
    }
}
