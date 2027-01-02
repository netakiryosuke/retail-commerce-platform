package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CartRepository {
    Optional<Cart> findById(UUID cartId);

    Optional<Cart> findByIdForUpdate(UUID cartId);

    void insertOwned(Cart cart, Instant createdAt);

    boolean updateItems(Cart previous, Cart changed, Instant updatedAt);

    boolean updateClaimed(Cart previous, Cart claimed, Instant claimedAt);
}
