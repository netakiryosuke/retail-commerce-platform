package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.Checkout;
import java.util.Optional;
import java.util.UUID;

public interface CheckoutRepository {
    Checkout save(Checkout checkout);

    Optional<Checkout> findById(UUID checkoutId);

    Optional<Checkout> findByIdForUpdate(UUID checkoutId);
}
