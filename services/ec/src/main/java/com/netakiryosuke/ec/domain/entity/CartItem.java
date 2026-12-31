package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record CartItem(
        @NotNull
        UUID skuId,
        @Positive
        @Max(9_007_199_254_740_991L)
        long quantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long lineVersion
) {
    public CartItem(UUID skuId, long quantity, long lineVersion) {
        this.skuId = skuId;
        this.quantity = quantity;
        this.lineVersion = lineVersion;
        DomainValidator.validate(this);
    }

    public CartItem add(long additionalQuantity) {
        if (additionalQuantity <= 0) {
            throw new IllegalArgumentException("Cart item quantity must be positive");
        }
        return updateQuantity(Math.addExact(quantity, additionalQuantity));
    }

    public CartItem updateQuantity(long newQuantity) {
        return new CartItem(skuId, newQuantity, Math.incrementExact(lineVersion));
    }
}
