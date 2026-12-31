package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.util.Optional;

public interface AuthorizationRepository {
    Optional<Authorization> findByMerchantIdAndId(String merchantId, AuthorizationId authorizationId);

    Optional<Authorization> findByMerchantIdAndMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId);

    Optional<Authorization> findForUpdateByMerchantIdAndId(String merchantId, AuthorizationId authorizationId);

    /**
     * ApplicationServiceの単一TXで受付またはロック済み正本から検証したDomain遷移を保存する。
     * 既存与信の更新前に業務遷移・期待版・操作証跡を照合し、同じTXで関連履歴も保存すること。
     * Repositoryの保存だけでは業務操作を成立させない。
     */
    Authorization save(Authorization authorization);
}
