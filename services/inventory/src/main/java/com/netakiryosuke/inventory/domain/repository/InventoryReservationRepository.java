package com.netakiryosuke.inventory.domain.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.util.List;
import java.util.Optional;

public interface InventoryReservationRepository {
    Optional<InventoryReservation> findById(ReservationId reservationId);

    Optional<InventoryReservation> findByIdForUpdate(ReservationId reservationId);

    InventoryReservation save(InventoryReservation reservation);

    Optional<InventoryReservation> findByCheckoutId(CheckoutId checkoutId);

    List<InventoryReservation> findBySkuIds(List<SkuId> skuIds);
}
