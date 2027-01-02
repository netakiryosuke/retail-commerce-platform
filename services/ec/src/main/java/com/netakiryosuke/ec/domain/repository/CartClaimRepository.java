package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.CartClaim;
import java.util.Optional;
import java.util.UUID;

public interface CartClaimRepository {
    Optional<CartClaim> findById(UUID cartClaimId);

    Optional<CartClaim> findByCartId(UUID cartId);

    CartClaim save(CartClaim cartClaim);
}
