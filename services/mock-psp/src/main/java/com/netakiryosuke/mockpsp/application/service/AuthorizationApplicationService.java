package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.application.exception.CaptureNotFoundException;
import com.netakiryosuke.mockpsp.application.port.CaptureIdGenerator;
import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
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
public class AuthorizationApplicationService {
    private final AuthorizationRepository authorizationRepository;
    private final Clock clock;
    private final PspOperationRepository pspOperationRepository;
    private final ObjectProvider<PspOperationDigester> operationDigester;
    private final ObjectProvider<CaptureIdGenerator> captureIdGenerator;

    public AuthorizationApplicationService(AuthorizationRepository authorizationRepository, Clock clock,
            PspOperationRepository pspOperationRepository, ObjectProvider<PspOperationDigester> operationDigester,
            ObjectProvider<CaptureIdGenerator> captureIdGenerator) {
        this.authorizationRepository = authorizationRepository;
        this.clock = clock;
        this.pspOperationRepository = pspOperationRepository;
        this.operationDigester = operationDigester;
        this.captureIdGenerator = captureIdGenerator;
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.authorization.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Authorization> search(MerchantAttemptId merchantAttemptId) {
        String merchantId = currentMerchantId();
        Optional<Authorization> observed = authorizationRepository.findByMerchantIdAndMerchantAttemptId(
                merchantId, merchantAttemptId);
        if (observed.isEmpty()) {
            return List.of();
        }
        Authorization candidate = observed.orElseThrow();
        if (!Objects.equals(merchantId, candidate.merchantId()) || !merchantAttemptId.equals(candidate.merchantAttemptId())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        return List.of(candidate.resolve(clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.authorization.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Authorization lookup(AuthorizationId authorizationId) {
        return findAuthorization(authorizationId).orElseThrow(AuthorizationNotFoundException::new);
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.authorization.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AuthorizationVoid lookupVoid(AuthorizationId authorizationId) {
        return findAuthorization(authorizationId).map(Authorization::authorizationVoid)
                .orElseThrow(AuthorizationVoidNotFoundException::new);
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.void')""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AuthorizationVoid voidAuthorization(AuthorizationId authorizationId, IdempotencyKey idempotencyKey) {
        String merchantId = currentMerchantId();
        PspOperationDigester digester = operationDigester.getIfAvailable();
        if (digester == null) {
            throw new IllegalStateException("PSP write operation unavailable");
        }
        Authorization authorization = authorizationRepository.findForUpdateByMerchantIdAndId(merchantId, authorizationId)
                .orElseThrow(AuthorizationNotFoundException::new);
        if (!Objects.equals(merchantId, authorization.merchantId()) || !authorizationId.equals(authorization.id())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        OperationDigest keyHash = digester.keyHash(merchantId, PspOperationType.VOID, idempotencyKey);
        OperationDigest inputHash = digester.voidInputHash(merchantId, authorizationId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Optional<PspOperation> observed = pspOperationRepository.findByMerchantIdAndOperationAndKeyHash(
                merchantId, PspOperationType.VOID, keyHash);
        if (observed.isPresent()) {
            PspOperation operation = observed.orElseThrow();
            if (!operation.replay(merchantId, PspOperationType.VOID, keyHash, inputHash)
                    .equals(authorizationId.value()) || authorization.authorizationVoid() == null) {
                throw new IllegalStateException("PSP operation result conflict");
            }
            return authorization.resolve(now).authorizationVoid();
        }
        Authorization updated = authorization.beginVoid(new OperationDecision(OperationOutcome.SUCCEEDED, now, null), now);
        authorizationRepository.save(updated);
        pspOperationRepository.save(new PspOperation(merchantId, PspOperationType.VOID, keyHash,
                inputHash, authorizationId.value(), now));
        return updated.authorizationVoid();
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.capture')""")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Capture capture(AuthorizationId authorizationId, Money captureAmount, IdempotencyKey idempotencyKey) {
        String merchantId = currentMerchantId();
        PspOperationDigester digester = operationDigester.getIfAvailable();
        CaptureIdGenerator idGenerator = captureIdGenerator.getIfAvailable();
        if (digester == null || idGenerator == null) {
            throw new IllegalStateException("PSP write operation unavailable");
        }
        Authorization authorization = authorizationRepository.findForUpdateByMerchantIdAndId(merchantId, authorizationId)
                .orElseThrow(AuthorizationNotFoundException::new);
        if (!Objects.equals(merchantId, authorization.merchantId()) || !authorizationId.equals(authorization.id())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        OperationDigest keyHash = digester.keyHash(merchantId, PspOperationType.CAPTURE, idempotencyKey);
        OperationDigest inputHash = digester.captureInputHash(merchantId, authorizationId, captureAmount);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Optional<PspOperation> observed = pspOperationRepository.findByMerchantIdAndOperationAndKeyHash(
                merchantId, PspOperationType.CAPTURE, keyHash);
        if (observed.isPresent()) {
            PspOperation operation = observed.orElseThrow();
            Capture existing = authorization.capture();
            if (existing == null || !operation.replay(merchantId, PspOperationType.CAPTURE, keyHash, inputHash)
                    .equals(existing.id().value()) || !operation.createdAt().equals(existing.acceptedAt())
                    || !existing.amount().equals(captureAmount)) {
                throw new IllegalStateException("PSP operation result conflict");
            }
            return authorization.resolve(now).capture();
        }
        CaptureId captureId = idGenerator.generate();
        Authorization updated = authorization.beginCapture(captureId, captureAmount,
                new OperationDecision(OperationOutcome.SUCCEEDED, now, null), now);
        authorizationRepository.save(updated);
        pspOperationRepository.save(new PspOperation(merchantId, PspOperationType.CAPTURE, keyHash,
                inputHash, captureId.value(), now));
        return updated.capture();
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.capture.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Capture> searchCaptures(AuthorizationId authorizationId) {
        return findAuthorization(authorizationId).map(Authorization::capture).stream().toList();
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.capture.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Capture lookupCapture(CaptureId captureId) {
        String merchantId = currentMerchantId();
        Authorization authorization = authorizationRepository.findByMerchantIdAndCaptureId(merchantId, captureId)
                .orElseThrow(CaptureNotFoundException::new);
        if (!Objects.equals(merchantId, authorization.merchantId()) || authorization.capture() == null
                || !captureId.equals(authorization.capture().id())) {
            throw new IllegalStateException("Stored capture scope mismatch");
        }
        return authorization.resolve(clock.instant().truncatedTo(ChronoUnit.MICROS)).capture();
    }

    private Optional<Authorization> findAuthorization(AuthorizationId authorizationId) {
        String merchantId = currentMerchantId();
        return authorizationRepository.findByMerchantIdAndId(merchantId, authorizationId).map(authorization -> {
            if (!Objects.equals(merchantId, authorization.merchantId()) || !authorizationId.equals(authorization.id())) {
                throw new IllegalStateException("Stored authorization scope mismatch");
            }
            return authorization.resolve(clock.instant().truncatedTo(ChronoUnit.MICROS));
        });
    }

    private static String currentMerchantId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof PspAuthentication psp) || !psp.isAuthenticated()) {
            throw new AccessDeniedException("PSP authentication is required");
        }
        return psp.getPrincipal();
    }
}
