package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.entity.OrderEventProgress;
import java.util.Optional;
import java.util.UUID;

public interface OrderEventProgressRepository {
    Optional<OrderEventProgress> findByIdForUpdate(UUID orderId);
    OrderEventProgress save(OrderEventProgress progress);
}
