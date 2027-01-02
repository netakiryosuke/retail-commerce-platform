package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointReservationOperation;
import java.util.Optional;

public interface PointReservationOperationRepository {
    Optional<PointReservationOperation> findById(String operationKey);
}
