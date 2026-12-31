package com.netakiryosuke.productmaster.domain.validation;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;

public final class DomainValidator {
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = VALIDATOR_FACTORY.getValidator();

    private DomainValidator() {
    }

    public static <T> void validate(T target) {
        if (!VALIDATOR.validate(target).isEmpty()) {
            // 生の制約違反値（原価など）を例外に載せない。
            throw new ConstraintViolationException("Invalid domain state", Set.of());
        }
    }
}
