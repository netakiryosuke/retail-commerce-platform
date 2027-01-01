package com.netakiryosuke.inventory.domain.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import java.util.Optional;

public interface InventoryReservationRepository {
    Optional<InventoryReservation> findById(ReservationId reservationId);

    Optional<InventoryReservation> findByCheckoutId(CheckoutId checkoutId);
}
