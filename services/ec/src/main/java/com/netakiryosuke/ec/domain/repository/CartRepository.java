package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CartRepository {
    Optional<Cart> findById(UUID cartId);

    Optional<Cart> findByIdForUpdate(UUID cartId);

    Cart save(Cart cart, Instant createdAt);

    boolean save(Cart previous, Cart changed, Instant updatedAt);
}
