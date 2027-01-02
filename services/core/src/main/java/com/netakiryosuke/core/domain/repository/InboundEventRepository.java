package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.entity.InboundEvent;
import java.util.List;

public interface InboundEventRepository {
    List<InboundEvent> findByEvidenceKeys(InboundEvent evidence);
    InboundEvent save(InboundEvent inboundEvent);
}
