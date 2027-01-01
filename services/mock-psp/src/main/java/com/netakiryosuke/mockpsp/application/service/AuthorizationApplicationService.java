package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.time.Clock;
import java.time.Instant;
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

    @PreAuthorize("isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication)"
            + " and hasAuthority('SCOPE_psp.authorization.read')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Authorization> search(MerchantAttemptId merchantAttemptId) {
        String merchantId = currentMerchant();
        Optional<Authorization> observed = authorizationRepository.findByMerchantIdAndMerchantAttemptId(
                merchantId, merchantAttemptId);
        if (observed.isEmpty()) {
            return List.of();
        }
        Authorization candidate = observed.orElseThrow();
        if (!Objects.equals(merchantId, candidate.merchantId()) || !merchantAttemptId.equals(candidate.merchantAttemptId())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        return List.of(resolve(candidate));
    }

    @PreAuthorize("isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication)"
            + " and hasAuthority('SCOPE_psp.authorization.read')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Authorization lookup(AuthorizationId authorizationId) {
        String merchantId = currentMerchant();
        Authorization authorization = authorizationRepository.findByMerchantIdAndId(merchantId, authorizationId)
                .orElseThrow(AuthorizationNotFoundException::new);
        if (!Objects.equals(merchantId, authorization.merchantId()) || !authorizationId.equals(authorization.id())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        return resolve(authorization);
    }

    private Authorization resolve(Authorization authorization) {
        Instant observedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return authorization.resolve(observedAt);
    }

    private static String currentMerchant() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof PspAuthentication psp) || !psp.isAuthenticated()) {
            throw new AccessDeniedException("PSP authentication is required");
        }
        return psp.getPrincipal();
    }
}
