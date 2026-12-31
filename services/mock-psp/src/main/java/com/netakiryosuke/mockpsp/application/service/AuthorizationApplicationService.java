package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthorizationApplicationService {
    private final AuthorizationRepository authorizationRepository;
    private final Clock clock;

    AuthorizationApplicationService(AuthorizationRepository authorizationRepository, Clock clock) {
        this.authorizationRepository = authorizationRepository;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<Authorization> search(String merchantId, MerchantAttemptId merchantAttemptId) {
        requireMerchant(merchantId);
        Optional<Authorization> observed = authorizationRepository.findByMerchantIdAndMerchantAttemptId(
                merchantId, merchantAttemptId);
        if (observed.isEmpty()) {
            return List.of();
        }
        Authorization candidate = observed.orElseThrow();
        if (!merchantId.equals(candidate.merchantId()) || !merchantAttemptId.equals(candidate.merchantAttemptId())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        Authorization locked = lock(merchantId, candidate.id());
        if (!merchantAttemptId.equals(locked.merchantAttemptId())) {
            throw new IllegalStateException("Stored authorization attempt mismatch");
        }
        return List.of(resolve(locked));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Authorization lookup(String merchantId, AuthorizationId authorizationId) {
        requireMerchant(merchantId);
        return resolve(lock(merchantId, authorizationId));
    }

    private Authorization lock(String merchantId, AuthorizationId authorizationId) {
        Authorization authorization = authorizationRepository.findForUpdateByMerchantIdAndId(merchantId, authorizationId)
                .orElseThrow(AuthorizationNotFoundException::new);
        if (!merchantId.equals(authorization.merchantId()) || !authorizationId.equals(authorization.id())) {
            throw new IllegalStateException("Stored authorization scope mismatch");
        }
        return authorization;
    }

    private Authorization resolve(Authorization authorization) {
        Instant observedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Authorization resolved = authorization.resolve(observedAt);
        if (resolved != authorization) {
            return authorizationRepository.save(resolved);
        }
        return authorization;
    }

    private static void requireMerchant(String merchantId) {
        if (merchantId == null || merchantId.isBlank() || merchantId.codePointCount(0, merchantId.length()) > 128
                || merchantId.codePoints().anyMatch(value -> value == 0
                    || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException("Merchant scope is invalid");
        }
    }
}
