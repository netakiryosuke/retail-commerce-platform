package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointReservation;
import java.util.Optional;
import java.util.UUID;

public interface PointReservationRepository {
    Optional<PointReservation> findById(UUID reservationId);

    Optional<PointReservation> findByCheckoutIdAndAttemptId(UUID checkoutId, UUID attemptId);
}
