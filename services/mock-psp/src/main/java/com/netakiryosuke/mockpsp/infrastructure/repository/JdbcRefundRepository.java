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
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockCaptureForRefund(String merchantId, CaptureId captureId) {
        return refundDao.lockCaptureForRefund(merchantId, captureId.value());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Refund> findAllByMerchantIdAndCaptureId(String merchantId, CaptureId captureId) {
        if (!refundDao.lockCaptureForRefund(merchantId, captureId.value())) {
            throw new IllegalStateException("Refund capture unavailable");
        }
        List<RefundRow> rows = refundDao.selectAllByCaptureId(captureId.value());
        if (rows.stream().anyMatch(row -> !Objects.equals(row.merchantId(), merchantId)
                || !captureId.value().equals(row.captureId()))) {
            throw new IllegalStateException("Stored refund scope mismatch");
        }
        return rows.stream().map(JdbcRefundRepository::restore).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Refund save(Refund refund) {
        if (!refundDao.lockCaptureForRefund(refund.merchantId(), refund.captureId().value())) {
            throw new IllegalStateException("Refund capture unavailable");
        }
        if (refund.decision().effectiveAt().getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Refund timestamp is not representable in PostgreSQL");
        }
        RefundRow row = new RefundRow(refund.id().value(), refund.captureId().value(), refund.merchantId(),
                refund.merchantRefundReference().value(), refund.amount().amount(), refund.amount().currency().name(),
                refund.state().name(), refund.decision().outcome().name(),
                refund.decision().effectiveAt().atOffset(ZoneOffset.UTC),
                refund.decision().failureCode() == null ? null : refund.decision().failureCode().name());
        if (refundDao.insert(row) != 1) {
            throw new IllegalStateException("Refund write state conflict");
        }
        return refund;
    }

    private static Refund restore(RefundRow row) {
        return new Refund(new RefundId(row.id()), new CaptureId(row.captureId()), row.merchantId(),
                new MerchantRefundReference(row.merchantRefundReference()),
                new Money(row.amount(), Money.Currency.valueOf(row.currency())),
                OperationState.valueOf(row.state()), new OperationDecision(OperationOutcome.valueOf(row.finalOutcome()),
                        row.effectiveAt().toInstant(), row.failureCode() == null ? null : FailureCode.valueOf(row.failureCode())));
    }
}
