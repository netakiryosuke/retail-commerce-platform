package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.event.OrderEvent;

public interface OrderEventRepository {
    OrderEvent save(OrderEvent event);
}
