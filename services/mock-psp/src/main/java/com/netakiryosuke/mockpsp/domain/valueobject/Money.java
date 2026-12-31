package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record Money(
    @Min(1)
    @Max(9007199254740991L)
    long amount,
    @NotNull
    Currency currency
) {
    public Money(long amount, Currency currency) {
        this.amount = amount;
        this.currency = currency;
        DomainValidator.validate(this);
    }

    public enum Currency {
        JPY
    }
}
