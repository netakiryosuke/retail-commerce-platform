package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import java.util.Optional;
import java.util.UUID;

public interface PointTransactionRepository {
    Optional<PointTransaction> findById(UUID pointTransactionId);
}
