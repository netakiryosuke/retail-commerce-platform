package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.Order;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository {
    Order save(Order order);

    Optional<Order> findById(UUID orderId);

    Optional<Order> findByIdForUpdate(UUID orderId);
}
