package com.netakiryosuke.member.domain.validation;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

public final class DomainValidator {
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = VALIDATOR_FACTORY.getValidator();

    private DomainValidator() {}

    public static <T> void validate(T target) {
        if (!VALIDATOR.validate(target).isEmpty()) {
            // 制約違反には拒否した個人情報が含まれるため、その例外・値を外部に渡さない。
            throw new IllegalArgumentException("ドメインの入力制約に違反しています");
        }
    }
}
