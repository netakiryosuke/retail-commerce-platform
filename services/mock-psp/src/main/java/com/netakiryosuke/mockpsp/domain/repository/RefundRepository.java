package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import java.util.List;
import java.util.Optional;

public interface RefundRepository {
    Optional<Refund> findByMerchantIdAndId(String merchantId, RefundId refundId);

    Optional<Refund> findByMerchantIdAndMerchantRefundReference(String merchantId,
            MerchantRefundReference merchantRefundReference);
    /**
     * 元captureの確定成功と商店所属を検証し、返金受付TXの終了まで行ロックを保持する。
     */
    boolean lockCaptureForRefund(String merchantId, CaptureId captureId);

    List<Refund> findAllByMerchantIdAndCaptureId(String merchantId, CaptureId captureId);

    /**
     * 元captureロック下でDomainの返金枠・冪等性を確認済みの新規返金を追記する。
     * 操作証跡の追記と同じ受付TXで呼び出す。
     */
    Refund save(Refund refund);
}
