package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.port.CaptureIdGenerator;
import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import com.netakiryosuke.mockpsp.infrastructure.security.HmacPspOperationDigester;
import com.netakiryosuke.mockpsp.application.port.AuthorizationIdGenerator;
import com.netakiryosuke.mockpsp.application.port.MockVerificationTokenVerifier;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;

@SpringJUnitConfig(VoidApplicationMethodSecurityTest.TestConfiguration.class)
class VoidApplicationMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String MERCHANT = "fixture-merchant";

    @Autowired
    private AuthorizationApplicationService service;

    @Autowired
    private AuthorizationRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PspOperationRepository operations;

    @Autowired
    private CaptureIdGenerator generator;

    @BeforeEach
    void prepare() {
        Mockito.reset(repository, transactionManager, operations, generator);
        Mockito.when(transactionManager.getTransaction(ArgumentMatchers.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static final AuthorizationId AUTHORIZATION_ID = new AuthorizationId(
            UUID.fromString("00000000-0000-7000-8000-000000000001"));
    private static final Money AMOUNT = new Money(100, Money.Currency.JPY);
    private static final IdempotencyKey KEY = new IdempotencyKey("fixture-key-123456");

    @Test
    @DisplayName("元与信の行ロックとoperation照合後に一回だけ取消を記録する")
    void voidWithinTransaction() {
        // Given
        authenticate("psp.void");
        Mockito.when(repository.findForUpdateByMerchantIdAndId(MERCHANT, AUTHORIZATION_ID))
                .thenReturn(Optional.of(authorized()));
        Mockito.when(operations.findByMerchantIdAndOperationAndKeyHash(MERCHANT, PspOperationType.VOID, keyHash()))
                .thenReturn(Optional.empty());
        // When
        AuthorizationVoid result = service.voidAuthorization(AUTHORIZATION_ID, KEY);
        // Then
        Assertions.assertThat(result.authorizationId()).isEqualTo(AUTHORIZATION_ID);
        Assertions.assertThat(result.state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(result.completedAt()).isEqualTo(NOW);
        InOrder order = Mockito.inOrder(repository, operations);
        order.verify(repository).findForUpdateByMerchantIdAndId(MERCHANT, AUTHORIZATION_ID);
        order.verify(operations).findByMerchantIdAndOperationAndKeyHash(MERCHANT, PspOperationType.VOID, keyHash());
        order.verify(repository).save(ArgumentMatchers.argThat(value ->
                value.authorizationVoid().equals(result) && value.state() == AuthorizationState.VOIDED));
        order.verify(operations).save(new PspOperation(MERCHANT, PspOperationType.VOID, keyHash(), inputHash(),
                AUTHORIZATION_ID.value(), NOW));
        Mockito.verifyNoInteractions(generator);
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(definition ->
                !definition.isReadOnly() && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_READ_COMMITTED));
        Mockito.verify(transactionManager).commit(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("同じキーの再送は遅延結果を評価し、別キーの再取消を拒否する")
    void replay() {
        // Given
        authenticate("psp.void");
        Instant acceptedAt = NOW.minusSeconds(1);
        Authorization authorization = authorized().beginVoid(
                new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null), acceptedAt);
        Mockito.when(repository.findForUpdateByMerchantIdAndId(MERCHANT, AUTHORIZATION_ID))
                .thenReturn(Optional.of(authorization));
        Mockito.when(operations.findByMerchantIdAndOperationAndKeyHash(MERCHANT, PspOperationType.VOID, keyHash()))
                .thenReturn(Optional.of(new PspOperation(MERCHANT, PspOperationType.VOID, keyHash(), inputHash(),
                        AUTHORIZATION_ID.value(), acceptedAt)));
        // When
        AuthorizationVoid result = service.voidAuthorization(AUTHORIZATION_ID, KEY);
        Throwable otherKey = Assertions.catchThrowable(() -> service.voidAuthorization(AUTHORIZATION_ID,
                new IdempotencyKey("fixture-key-123457")));
        // Then
        Assertions.assertThat(result.state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(result.completedAt()).isEqualTo(NOW);
        Assertions.assertThat(otherKey).isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(generator);
        Mockito.verify(repository, Mockito.never()).save(ArgumentMatchers.any());
        Mockito.verify(operations, Mockito.never()).save(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("期限切れの与信は取消不要成功の証跡を保存する")
    void expiresWithoutAction() {
        // Given
        authenticate("psp.void");
        Authorization expired = new Authorization(AUTHORIZATION_ID, authorized().paymentMethodId(), MERCHANT,
                authorized().merchantAttemptId(), AMOUNT, AuthorizationState.AUTHORIZED,
                AuthorizationDecision.authorized(NOW.minusSeconds(60), Duration.ofSeconds(60)), NOW, 0, null, null);
        Mockito.when(repository.findForUpdateByMerchantIdAndId(MERCHANT, AUTHORIZATION_ID))
                .thenReturn(Optional.of(expired));
        // When
        AuthorizationVoid result = service.voidAuthorization(AUTHORIZATION_ID, KEY);
        // Then
        Assertions.assertThat(result.state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(result.completedAt()).isEqualTo(NOW);
        Mockito.verify(repository).save(ArgumentMatchers.argThat(value ->
                value.state() == AuthorizationState.EXPIRED && result.equals(value.authorizationVoid())));
        Mockito.verify(operations).save(new PspOperation(MERCHANT, PspOperationType.VOID, keyHash(), inputHash(),
                AUTHORIZATION_ID.value(), NOW));
    }

    @Test
    @DisplayName("別元与信の同じキーは取消子取引を含むTXをrollbackする")
    void rollbackOnKeyConflict() {
        // Given
        authenticate("psp.void");
        Mockito.when(repository.findForUpdateByMerchantIdAndId(MERCHANT, AUTHORIZATION_ID))
                .thenReturn(Optional.of(authorized()));
        Mockito.when(operations.save(ArgumentMatchers.any())).thenThrow(new IllegalStateException("PSP write state conflict"));
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.voidAuthorization(AUTHORIZATION_ID, KEY));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class).hasMessage("PSP write state conflict");
        Mockito.verify(repository).save(ArgumentMatchers.any());
        Mockito.verify(transactionManager).rollback(ArgumentMatchers.any());
        Mockito.verify(transactionManager, Mockito.never()).commit(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("鍵未配備では変更処理を開始しない")
    void unavailableDependencies() {
        // Given
        authenticate("psp.void");
        StaticListableBeanFactory emptyBeans = new StaticListableBeanFactory();
        AuthorizationApplicationService unavailable = new AuthorizationApplicationService(repository,
                Clock.fixed(NOW, ZoneOffset.UTC), operations, emptyBeans.getBeanProvider(PspOperationDigester.class),
                emptyBeans.getBeanProvider(CaptureIdGenerator.class), Mockito.mock(PaymentCustomerRepository.class),
                Mockito.mock(MockVerificationRepository.class), emptyBeans.getBeanProvider(AuthorizationIdGenerator.class),
                emptyBeans.getBeanProvider(MockVerificationTokenVerifier.class), new PspAuthorizationProperties(Duration.ofDays(7)));
        // When
        Throwable failure = Assertions.catchThrowable(() -> unavailable.voidAuthorization(AUTHORIZATION_ID, KEY));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class).hasMessage("PSP write operation unavailable");
        Mockito.verifyNoInteractions(repository, operations, generator);
    }

    @Test
    @DisplayName("与信読取scopeでは取消TXを開始しない")
    void denyReadScope() {
        // Given
        authenticate("psp.authorization.read");
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.voidAuthorization(AUTHORIZATION_ID, KEY));
        // Then
        Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, operations, generator, transactionManager);
    }

    private static Authorization authorized() {
        return new Authorization(AUTHORIZATION_ID,
                new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003")),
                MERCHANT, new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002")),
                AMOUNT, AuthorizationState.AUTHORIZED, AuthorizationDecision.authorized(NOW.minusSeconds(60),
                Duration.ofSeconds(120)), NOW.plusSeconds(60), 0, null, null);
    }

    private static PspOperationDigester digester() {
        return new HmacPspOperationDigester(HexFormat.of().parseHex(
                "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"));
    }

    private static OperationDigest keyHash() {
        return digester().keyHash(MERCHANT, PspOperationType.VOID, KEY);
    }

    private static OperationDigest inputHash() {
        return digester().voidInputHash(MERCHANT, AUTHORIZATION_ID);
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
            return Mockito.mock(AuthorizationRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return Mockito.mock(PlatformTransactionManager.class);
        }

        @Bean
        PspOperationRepository operations() {
            return Mockito.mock(PspOperationRepository.class);
        }

        @Bean
        CaptureIdGenerator generator() {
            return Mockito.mock(CaptureIdGenerator.class);
        }

        @Bean
        PspOperationDigester operationDigester() {
            return digester();
        }

        @Bean
        AuthorizationApplicationService service(AuthorizationRepository repository,
                PspOperationRepository operations, ObjectProvider<PspOperationDigester> digester,
                ObjectProvider<CaptureIdGenerator> generator) {
            return new AuthorizationApplicationService(repository, Clock.fixed(NOW, ZoneOffset.UTC),
                    operations, digester, generator, Mockito.mock(PaymentCustomerRepository.class),
                    Mockito.mock(MockVerificationRepository.class), new StaticListableBeanFactory().getBeanProvider(AuthorizationIdGenerator.class),
                    new StaticListableBeanFactory().getBeanProvider(MockVerificationTokenVerifier.class),
                    new PspAuthorizationProperties(Duration.ofDays(7)));
        }
    }
}
