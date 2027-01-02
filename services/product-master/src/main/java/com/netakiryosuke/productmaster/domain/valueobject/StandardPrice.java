package com.netakiryosuke.productmaster.domain.valueobject;

import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record StandardPrice(
        @PositiveOrZero
        @Max(StandardPrice.MAX_YEN)
        long yen,
        @NotNull
        StandardPriceType type
) {
    public static final long MAX_YEN = 9007199254740991L;

    public StandardPrice(long yen, StandardPriceType type) {
        this.yen = yen;
        this.type = type;
        DomainValidator.validate(this);
    }
}
