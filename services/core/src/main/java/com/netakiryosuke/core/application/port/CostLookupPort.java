package com.netakiryosuke.core.application.port;

import com.netakiryosuke.core.domain.valueobject.EffectiveCost;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CostLookupPort {
    List<EffectiveCost> lookupEffectiveCosts(List<UUID> skuIds, Instant shipmentOccurredAt);
}
