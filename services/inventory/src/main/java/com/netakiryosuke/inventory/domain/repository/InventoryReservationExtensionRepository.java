package com.netakiryosuke.inventory.domain.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryReservationExtension;
import com.netakiryosuke.inventory.domain.valueobject.AttemptId;
import com.netakiryosuke.inventory.domain.valueobject.ExtensionId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import java.util.Optional;

public interface InventoryReservationExtensionRepository {
    Optional<InventoryReservationExtension> findById(ExtensionId extensionId);

    Optional<InventoryReservationExtension> findByReservationIdAndAttemptId(ReservationId reservationId, AttemptId attemptId);

    InventoryReservationExtension save(InventoryReservationExtension extension);
}
