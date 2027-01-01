package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(AuthorizationMethodSecurityTest.TestConfiguration.class)
class AuthorizationMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String MERCHANT = "fixture-merchant";

    @Autowired
    private AuthorizationApplicationService service;

    @Autowired
    private AuthorizationRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void prepare() {
        reset(repository, transactionManager);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("検索は認証済み商店だけを照会し結果未観測なら空一覧")
    void searchMerchant() {
        // Given
        authenticate("psp.authorization.read");
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId)).thenReturn(Optional.empty());
        // When
        List<Authorization> result = service.search(attemptId);
        // Then
        assertThat(result).isEmpty();
        verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId);
        verify(transactionManager).getTransaction(org.mockito.ArgumentMatchers.argThat(TransactionDefinition::isReadOnly));
    }

    @Test
    @DisplayName("lookupは認証済み商店だけを照会し対象がなければ非公開")
    void lookupMerchant() {
        // Given
        authenticate("psp.authorization.read");
        AuthorizationId id = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
        when(repository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.empty());
        // When / Then
        assertThatThrownBy(() -> service.lookup(id)).hasMessage("Authorization not found");
        verify(repository).findByMerchantIdAndId(MERCHANT, id);
    }

    @Test
    @DisplayName("未認証または別操作scopeではRepositoryもTXも呼ばない")
    void deniedBeforeTransaction() {
        // Given
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        // When / Then
        assertThatThrownBy(() -> service.search(attemptId))
                .isInstanceOf(org.springframework.security.core.AuthenticationException.class);
        authenticate("psp.capture.read");
        assertThatThrownBy(() -> service.search(attemptId))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        // Then
        verifyNoInteractions(repository, transactionManager);
    }

    private static void authenticate(String scope) {
        PspTokenPolicy policy = new PspTokenPolicy(new PspSecurityProperties(true, ISSUER,
                ISSUER + "/protocol/openid-connect/certs", "fixture-sub", MERCHANT), Clock.fixed(NOW, ZoneOffset.UTC));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer(ISSUER).subject("fixture-sub").audience(List.of("psp-api"))
                .claim("azp", "ec-psp").claim("typ", "Bearer").claim("scope", scope)
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299)).build();
        SecurityContextHolder.getContext().setAuthentication(policy.authenticate(token));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @EnableTransactionManagement
    static class TestConfiguration {
        @Bean
        AuthorizationRepository repository() {
            return mock(AuthorizationRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        AuthorizationApplicationService service(AuthorizationRepository repository) {
            return new AuthorizationApplicationService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
