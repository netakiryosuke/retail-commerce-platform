package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.util.Optional;

public interface AuthorizationRepository {
    Optional<Authorization> findByMerchantIdAndId(String merchantId, AuthorizationId authorizationId);

    Optional<Authorization> findByMerchantIdAndMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId);

    Optional<Authorization> findForUpdateByMerchantIdAndId(String merchantId, AuthorizationId authorizationId);

    void insert(Authorization authorization);

    void update(Authorization current, Authorization authorization, long expectedVersion);
}
