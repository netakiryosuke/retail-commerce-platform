package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.OrderEventProgress;
import com.netakiryosuke.core.domain.repository.OrderEventProgressRepository;
import com.netakiryosuke.core.infrastructure.dao.OrderEventProgressDao;
import com.netakiryosuke.core.infrastructure.dto.OrderEventProgressRow;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcOrderEventProgressRepository implements OrderEventProgressRepository {
    private final OrderEventProgressDao dao;

    public JdbcOrderEventProgressRepository(OrderEventProgressDao dao) {
        this.dao = dao;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OrderEventProgress> findByIdForUpdate(UUID orderId) {
        return dao.selectByIdForUpdate(orderId).map(OrderEventProgressRow::toDomain);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public OrderEventProgress save(OrderEventProgress progress) {
        if (dao.update(progress) != 1) {
            throw new IllegalStateException("Order event progress update conflict");
        }
        return progress;
    }
}
