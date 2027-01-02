package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.application.exception.CaptureNotFoundException;
import com.netakiryosuke.mockpsp.application.exception.RefundNotFoundException;
import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.application.port.RefundIdGenerator;
import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.repository.RefundRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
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
    private final AuthorizationRepository authorizationRepository;
    private final PspOperationRepository pspOperationRepository;
    private final ObjectProvider<PspOperationDigester> operationDigester;
    private final ObjectProvider<RefundIdGenerator> refundIdGenerator;

    public RefundApplicationService(RefundRepository refundRepository, Clock clock,
            AuthorizationRepository authorizationRepository, PspOperationRepository pspOperationRepository,
            ObjectProvider<PspOperationDigester> operationDigester, ObjectProvider<RefundIdGenerator> refundIdGenerator) {
        this.refundRepository = refundRepository;
        this.clock = clock;
        this.authorizationRepository = authorizationRepository;
        this.pspOperationRepository = pspOperationRepository;
        this.operationDigester = operationDigester;
        this.refundIdGenerator = refundIdGenerator;
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.refund')""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Refund refund(CaptureId captureId, MerchantRefundReference merchantRefundReference,
            Money refundAmount, IdempotencyKey idempotencyKey) {
        String merchantId = currentMerchantId();
        PspOperationDigester digester = operationDigester.getIfAvailable();
        RefundIdGenerator idGenerator = refundIdGenerator.getIfAvailable();
        if (digester == null || idGenerator == null) {
            throw new IllegalStateException("PSP write operation unavailable");
        }
        OperationDigest keyHash = digester.keyHash(merchantId, PspOperationType.REFUND, idempotencyKey);
        OperationDigest inputHash = digester.refundInputHash(merchantId, captureId, merchantRefundReference, refundAmount);
        List<Refund> history = refundRepository.findAllForUpdateByMerchantIdAndCaptureId(merchantId, captureId);
        Authorization authorization = authorizationRepository.findByMerchantIdAndCaptureId(merchantId, captureId)
                .orElseThrow(CaptureNotFoundException::new);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Capture capture = authorization.resolve(now).capture();
        if (!Objects.equals(merchantId, authorization.merchantId()) || capture == null
                || !captureId.equals(capture.id()) || capture.state() != OperationState.SUCCEEDED
                || now.isBefore(capture.decision().effectiveAt())) {
            throw new IllegalStateException("Refund capture unavailable");
        }
        Optional<PspOperation> observed = pspOperationRepository.findByMerchantIdAndOperationAndKeyHash(
                merchantId, PspOperationType.REFUND, keyHash);
        Optional<Refund> existing = refundRepository.findByMerchantIdAndMerchantRefundReference(merchantId, merchantRefundReference);
        if (observed.isPresent()) {
            PspOperation operation = observed.orElseThrow();
            Refund refund = existing.orElseThrow(() -> new IllegalStateException("PSP operation result conflict"));
            if (!operation.replay(merchantId, PspOperationType.REFUND, keyHash, inputHash).equals(refund.id().value())
                    || !Objects.equals(merchantId, refund.merchantId()) || !captureId.equals(refund.captureId())
                    || !merchantRefundReference.equals(refund.merchantRefundReference()) || !refundAmount.equals(refund.amount())
                    || !history.contains(refund) || operation.createdAt().isBefore(capture.decision().effectiveAt())
                    || operation.createdAt().isAfter(refund.decision().effectiveAt()) || now.isBefore(operation.createdAt())) {
                throw new IllegalStateException("PSP operation result conflict");
            }
            return refund.resolve(now);
        }
        if (existing.isPresent()) {
            throw new IllegalStateException("Merchant refund already exists");
        }
        if (!capture.canRefund(refundAmount, merchantId, history, now)) {
            throw new IllegalStateException("Refund amount exceeds available capture amount");
        }
        Refund refund = Refund.accept(idGenerator.generate(), captureId, merchantId, merchantRefundReference, refundAmount,
                new OperationDecision(OperationOutcome.SUCCEEDED, now, null), now);
        refundRepository.save(refund);
        pspOperationRepository.save(new PspOperation(merchantId, PspOperationType.REFUND, keyHash,
                inputHash, refund.id().value(), now));
        return refund;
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
