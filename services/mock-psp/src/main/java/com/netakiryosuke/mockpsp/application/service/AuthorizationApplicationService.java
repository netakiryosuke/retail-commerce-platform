package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.application.exception.CaptureNotFoundException;
import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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

    public AuthorizationApplicationService(AuthorizationRepository authorizationRepository, Clock clock) {
        this.authorizationRepository = authorizationRepository;
        this.clock = clock;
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
