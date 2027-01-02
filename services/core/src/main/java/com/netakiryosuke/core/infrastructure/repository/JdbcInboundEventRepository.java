package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.InboundEvent;
import com.netakiryosuke.core.domain.repository.InboundEventRepository;
import com.netakiryosuke.core.infrastructure.dao.InboundEventDao;
import com.netakiryosuke.core.infrastructure.dto.InboundEventRow;
import java.util.List;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcInboundEventRepository implements InboundEventRepository {
    private final InboundEventDao dao;

    public JdbcInboundEventRepository(InboundEventDao dao) {
        this.dao = dao;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<InboundEvent> findByEvidenceKeys(InboundEvent evidence) {
        return dao.selectByEvidenceKeys(evidence).stream().map(InboundEventRow::toDomain).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public InboundEvent save(InboundEvent inboundEvent) {
        String eventType = switch (inboundEvent.eventType()) {
            case ORDER_ACCEPTED -> "OrderAccepted";
            case ORDER_CANCELLED -> "OrderCancelled";
            case ORDER_SHIPPED -> "OrderShipped";
            case RETURN_REFUNDED -> "ReturnRefunded";
        };
        dao.insert(inboundEvent, eventType);
        return inboundEvent;
    }
}
