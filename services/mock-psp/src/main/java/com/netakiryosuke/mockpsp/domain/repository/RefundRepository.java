package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import java.util.Optional;

public interface RefundRepository {
    Optional<Refund> findByMerchantIdAndId(String merchantId, RefundId refundId);

    Optional<Refund> findByMerchantIdAndMerchantRefundReference(String merchantId,
            MerchantRefundReference merchantRefundReference);
}
