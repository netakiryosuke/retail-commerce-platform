package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.PurchaseAdmission;
import java.util.Optional;
import java.util.UUID;

public interface PurchaseAdmissionRepository {
    Optional<PurchaseAdmission> findByCheckoutIdForUpdate(UUID checkoutId);

    PurchaseAdmission save(PurchaseAdmission admission);
}
