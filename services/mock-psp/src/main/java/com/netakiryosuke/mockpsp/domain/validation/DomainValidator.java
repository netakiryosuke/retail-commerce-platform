package com.netakiryosuke.mockpsp.domain.validation;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

public final class DomainValidator {
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = VALIDATOR_FACTORY.getValidator();

    private DomainValidator() {
    }

    public static <T> void validate(T target) {
        if (!VALIDATOR.validate(target).isEmpty()) {
            throw new IllegalArgumentException("Invalid mock PSP domain state");
        }
    }
}
