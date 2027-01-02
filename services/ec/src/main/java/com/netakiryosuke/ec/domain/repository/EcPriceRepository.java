package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.EcPrice;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EcPriceRepository {
    List<EcPrice> findByEcProductIdAndSkuId(UUID ecProductId, UUID skuId);

    Optional<EcPrice> findByEcProductIdAndSkuIdAndId(UUID ecProductId, UUID skuId, UUID ecPriceId);

    EcPrice save(EcPrice ecPrice);
}
