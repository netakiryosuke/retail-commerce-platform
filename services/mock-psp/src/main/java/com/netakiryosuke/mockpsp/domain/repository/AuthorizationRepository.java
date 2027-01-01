package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.util.Optional;

public interface AuthorizationRepository {
    Optional<Authorization> findByMerchantIdAndId(String merchantId, AuthorizationId authorizationId);

    Optional<Authorization> findByMerchantIdAndMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId);

    Optional<Authorization> findByMerchantIdAndCaptureId(String merchantId, CaptureId captureId);

    Optional<Authorization> findForUpdateByMerchantIdAndId(String merchantId, AuthorizationId authorizationId);

    /**
     * 操作証跡と受付時刻を別表に保持するため、関連する確認消費・操作記録と同じTXで保存する。
     */
    Authorization save(Authorization authorization);
}
