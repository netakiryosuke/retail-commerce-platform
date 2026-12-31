package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.time.Instant;
import java.util.Optional;

public interface AuthorizationRepository {
    Optional<Authorization> findById(String merchantId, AuthorizationId authorizationId);

    Optional<Authorization> findByMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId);

    Optional<Authorization> findByIdForUpdate(String merchantId, AuthorizationId authorizationId);

    void insert(AuthorizationAcceptance acceptance, PspOperation authorizationOperation);

    void update(Authorization authorization, long expectedVersion, Instant observedAt, Optional<PspOperation> newOperation);
}
