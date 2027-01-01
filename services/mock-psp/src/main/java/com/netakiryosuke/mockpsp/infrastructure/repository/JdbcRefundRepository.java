package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.repository.RefundRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import com.netakiryosuke.mockpsp.infrastructure.dao.RefundDao;
import com.netakiryosuke.mockpsp.infrastructure.dto.RefundRow;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcRefundRepository implements RefundRepository {
    private final RefundDao refundDao;

    public JdbcRefundRepository(RefundDao refundDao) {
        this.refundDao = refundDao;
    }

    @Override
    public Optional<Refund> findByMerchantIdAndId(String merchantId, RefundId refundId) {
        return refundDao.selectByMerchantIdAndId(merchantId, refundId.value())
                .map(JdbcRefundRepository::restore);
    }

    @Override
    public Optional<Refund> findByMerchantIdAndMerchantRefundReference(String merchantId,
            MerchantRefundReference merchantRefundReference) {
        return refundDao.selectByMerchantIdAndMerchantRefundReference(merchantId, merchantRefundReference.value())
                .map(JdbcRefundRepository::restore);
    }

    private static Refund restore(RefundRow row) {
        return new Refund(new RefundId(row.id()), new CaptureId(row.captureId()), row.merchantId(),
                new MerchantRefundReference(row.merchantRefundReference()),
                new Money(row.amount(), Money.Currency.valueOf(row.currency())),
                OperationState.valueOf(row.state()), new OperationDecision(OperationOutcome.valueOf(row.finalOutcome()),
                        row.effectiveAt().toInstant(), row.failureCode() == null ? null : FailureCode.valueOf(row.failureCode())));
    }
}
