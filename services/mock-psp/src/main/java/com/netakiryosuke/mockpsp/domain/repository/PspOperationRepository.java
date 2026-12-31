package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.util.Optional;

public interface PspOperationRepository {
    Optional<PspOperation> findByMerchantIdAndOperationAndKeyHash(String merchantId, PspOperationType operation, OperationDigest keyHash);
    PspOperation save(PspOperation operation);
}
