package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.application.exception.RefundNotFoundException;
import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.repository.RefundRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundApplicationService {
    private final RefundRepository refundRepository;
    private final Clock clock;

    public RefundApplicationService(RefundRepository refundRepository, Clock clock) {
        this.refundRepository = refundRepository;
        this.clock = clock;
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.refund.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Refund> search(MerchantRefundReference merchantRefundReference) {
        String merchantId = currentMerchantId();
        return refundRepository.findByMerchantIdAndMerchantRefundReference(merchantId, merchantRefundReference)
                .map(refund -> {
                    if (!Objects.equals(merchantId, refund.merchantId())
                            || !merchantRefundReference.equals(refund.merchantRefundReference())) {
                        throw new IllegalStateException("Stored refund scope mismatch");
                    }
                    return refund.resolve(clock.instant().truncatedTo(ChronoUnit.MICROS));
                }).stream().toList();
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.refund.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Refund lookup(RefundId refundId) {
        String merchantId = currentMerchantId();
        Refund refund = refundRepository.findByMerchantIdAndId(merchantId, refundId)
                .orElseThrow(RefundNotFoundException::new);
        if (!Objects.equals(merchantId, refund.merchantId()) || !refundId.equals(refund.id())) {
            throw new IllegalStateException("Stored refund scope mismatch");
        }
        return refund.resolve(clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    private static String currentMerchantId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof PspAuthentication psp) || !psp.isAuthenticated()) {
            throw new AccessDeniedException("PSP authentication is required");
        }
        return psp.getPrincipal();
    }
}
