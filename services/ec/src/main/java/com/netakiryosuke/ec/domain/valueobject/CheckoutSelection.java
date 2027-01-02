package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record CheckoutSelection(
        @NotNull UUID checkoutId,
        @NotNull UUID lineId,
        @NotNull UUID cartId,
        @NotNull UUID skuId,
        @Positive @Max(9_007_199_254_740_991L) long quantity,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long cartLineVersion
) {
    public CheckoutSelection(UUID checkoutId, UUID lineId, UUID cartId, UUID skuId, long quantity,
            long cartLineVersion) {
        this.checkoutId = checkoutId;
        this.lineId = lineId;
        this.cartId = cartId;
        this.skuId = skuId;
        this.quantity = quantity;
        this.cartLineVersion = cartLineVersion;
        DomainValidator.validate(this);
    }
}
