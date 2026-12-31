package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.CartState;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

public record CartClaim(
        @NotNull
        UUID id,
        @NotNull
        UUID cartId,
        @NotNull
        UUID memberId,
        @NotNull
        Instant claimedAt
) {
    public CartClaim(UUID id, UUID cartId, UUID memberId, Instant claimedAt) {
        this.id = id;
        this.cartId = cartId;
        this.memberId = memberId;
        this.claimedAt = claimedAt;
        DomainValidator.validate(this);
    }

    public static CartClaim confirmed(UUID id, Cart cart, Instant claimedAt) {
        if (id == null || id.version() != 7 || id.variant() != 2) {
            throw new IllegalArgumentException("Invalid generated cart claim identifier");
        }
        if (cart == null || cart.state() != CartState.CLAIMED) {
            throw new IllegalArgumentException("Claim requires a claimed cart");
        }
        return new CartClaim(id, cart.id(), cart.ownerMemberId(), claimedAt);
    }

    @Override
    public String toString() {
        return "CartClaim[redacted]";
    }
}
