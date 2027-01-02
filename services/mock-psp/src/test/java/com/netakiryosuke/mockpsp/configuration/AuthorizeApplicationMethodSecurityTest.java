package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.exception.MockVerificationNotFoundException;
import com.netakiryosuke.mockpsp.application.port.AuthorizationIdGenerator;
import com.netakiryosuke.mockpsp.application.port.CaptureIdGenerator;
import com.netakiryosuke.mockpsp.application.port.MockVerificationTokenVerifier;
import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MockVerificationToken;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import com.netakiryosuke.mockpsp.infrastructure.security.HmacPspOperationDigester;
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
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;

@SpringJUnitConfig(AuthorizeApplicationMethodSecurityTest.TestConfiguration.class)
class AuthorizeApplicationMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String MERCHANT = "fixture-merchant";
    private static final PaymentCustomerId CUSTOMER = new PaymentCustomerId(uuid(1));
    private static final PaymentMethodId METHOD = new PaymentMethodId(uuid(2));
    private static final MerchantAttemptId ATTEMPT = new MerchantAttemptId(uuid(3));
    private static final AuthorizationId AUTHORIZATION = new AuthorizationId(uuid(4));
    private static final VerificationId VERIFICATION = new VerificationId(uuid(5));
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);
    private static final IdempotencyKey KEY = new IdempotencyKey("fixture-key-123456");
    private static final MockVerificationToken TOKEN = new MockVerificationToken("fixture-verification");
    private static final MockVerification VERIFICATION_RECORD = MockVerification.issue(VERIFICATION,
            new OperationDigest("a".repeat(64)), "v1", METHOD, NOW.minusSeconds(30));

    @Autowired private AuthorizationApplicationService service;
    @Autowired private AuthorizationRepository authorizations;
    @Autowired private PaymentCustomerRepository customers;
    @Autowired private MockVerificationRepository verifications;
    @Autowired private PspOperationRepository operations;
    @Autowired private AuthorizationIdGenerator generator;
    @Autowired private MockVerificationTokenVerifier verifier;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PspOperationDigester digester;

    @BeforeEach
    void prepare() {
        Mockito.reset(authorizations, customers, verifications, operations, generator, verifier, transactionManager);
        Mockito.when(transactionManager.getTransaction(ArgumentMatchers.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("顧客・確認レコードの行ロック後に確認消費と与信・冪等証跡を同一TX保存する")
    void commitsOnce() {
        // Given
        authenticate("psp.authorize");
        prepareAcceptance(MockInstrumentCode.MOCK_VISA);
        // When
        Authorization result = authorize();
        // Then
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.AUTHORIZED);
        Assertions.assertThat(result.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
        InOrder order = Mockito.inOrder(customers, verifications, authorizations, operations);
        order.verify(customers).findForUpdateByMerchantIdAndId(MERCHANT, CUSTOMER);
        order.verify(operations).findByMerchantIdAndOperationAndKeyHash(MERCHANT, PspOperationType.AUTHORIZE, keyHash());
        order.verify(authorizations).findByMerchantIdAndMerchantAttemptId(MERCHANT, ATTEMPT);
        order.verify(verifications).findForUpdateByIdAndPaymentMethodId(VERIFICATION, METHOD);
        order.verify(verifications).save(VERIFICATION_RECORD.consume(METHOD, NOW));
        order.verify(authorizations).save(result);
        order.verify(operations).save(evidence());
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(definition ->
                !definition.isReadOnly() && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_READ_COMMITTED));
        Mockito.verify(transactionManager).commit(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("拒否fixtureは消費証跡付きDECLINEDとして保持する")
    void declinesFixture() {
        // Given
        authenticate("psp.authorize");
        prepareAcceptance(MockInstrumentCode.MOCK_DECLINE);
        // When
        Authorization result = authorize();
        // Then
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.DECLINED);
        Assertions.assertThat(result.failureCode()).isEqualTo(FailureCode.DECLINED);
        Assertions.assertThat(result.expiresAt()).isNull();
        Mockito.verify(verifications).save(VERIFICATION_RECORD.consume(METHOD, NOW));
        Mockito.verify(operations).save(evidence());
    }

    @Test
    @DisplayName("初回の結果は手段無効化や確認消費後も再検証・再採番せず同じ値を返す")
    void replaysWithoutReconsumption() {
        // Given
        authenticate("psp.authorize");
        PaymentCustomer customer = customer(MockInstrumentCode.MOCK_VISA);
        Authorization result = Authorization.accept(AUTHORIZATION, customer, MERCHANT, METHOD, ATTEMPT, AMOUNT,
                VERIFICATION_RECORD, customer.lookupPaymentMethod(METHOD).decideAuthorization(NOW, Duration.ofDays(7)), NOW)
                .authorization();
        Mockito.when(customers.findForUpdateByMerchantIdAndId(MERCHANT, CUSTOMER))
                .thenReturn(Optional.of(customer.deactivatePaymentMethod(METHOD)));
        Mockito.when(operations.findByMerchantIdAndOperationAndKeyHash(MERCHANT, PspOperationType.AUTHORIZE, keyHash()))
                .thenReturn(Optional.of(evidence()));
        Mockito.when(authorizations.findByMerchantIdAndMerchantAttemptId(MERCHANT, ATTEMPT))
                .thenReturn(Optional.of(result));
        // When
        Authorization replay = authorize();
        Throwable differentKey = Assertions.catchThrowable(() -> service.authorize(CUSTOMER, METHOD, ATTEMPT, AMOUNT,
                TOKEN, new IdempotencyKey("fixture-key-123457")));
        Throwable differentAmount = Assertions.catchThrowable(() -> service.authorize(CUSTOMER, METHOD, ATTEMPT,
                new Money(1001, Money.Currency.JPY), TOKEN, KEY));
        // Then
        Assertions.assertThat(replay).isEqualTo(result);
        Assertions.assertThat(differentKey).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(differentAmount).isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(verifications, generator, verifier);
        Mockito.verify(authorizations, Mockito.never()).save(ArgumentMatchers.any());
        Mockito.verify(operations, Mockito.never()).save(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("確認参照が真正でなければ未消費のまま拒否する")
    void rejectsInvalidToken() {
        // Given
        authenticate("psp.authorize");
        prepareAcceptance(MockInstrumentCode.MOCK_VISA);
        Mockito.when(verifier.matches(TOKEN, MERCHANT, CUSTOMER, METHOD, VERIFICATION_RECORD)).thenReturn(false);
        // When
        Throwable failure = Assertions.catchThrowable(this::authorize);
        // Then
        Assertions.assertThat(failure).isInstanceOf(MockVerificationNotFoundException.class);
        Mockito.verifyNoInteractions(generator);
        Mockito.verify(verifications, Mockito.never()).save(ArgumentMatchers.any());
        Mockito.verify(authorizations, Mockito.never()).save(ArgumentMatchers.any());
        Mockito.verify(operations, Mockito.never()).save(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("操作キー競合時は確認消費と与信保存ごとrollbackする")
    void rollsBackOnOperationConflict() {
        // Given
        authenticate("psp.authorize");
        prepareAcceptance(MockInstrumentCode.MOCK_VISA);
        Mockito.when(operations.save(ArgumentMatchers.any())).thenThrow(new IllegalStateException("PSP write state conflict"));
        // When
        Throwable failure = Assertions.catchThrowable(this::authorize);
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class).hasMessage("PSP write state conflict");
        Mockito.verify(verifications).save(VERIFICATION_RECORD.consume(METHOD, NOW));
        Mockito.verify(authorizations).save(ArgumentMatchers.any());
        Mockito.verify(transactionManager).rollback(ArgumentMatchers.any());
    }

    @Test
    @DisplayName("認可scopeが違う場合はTXも検索も開始しない")
    void rejectsReadScope() {
        // Given
        authenticate("psp.authorization.read");
        // When
        Throwable failure = Assertions.catchThrowable(this::authorize);
        // Then
        Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(transactionManager, customers, verifications, authorizations, operations, generator, verifier);
    }

    @Test
    @DisplayName("未配備の暗号・採番・確認鍵依存があればDBアクセス前に閉じる")
    void unavailableDependencies() {
        // Given
        authenticate("psp.authorize");
        StaticListableBeanFactory empty = new StaticListableBeanFactory();
        AuthorizationApplicationService unavailable = new AuthorizationApplicationService(authorizations,
                Clock.fixed(NOW, ZoneOffset.UTC), operations, empty.getBeanProvider(PspOperationDigester.class),
                empty.getBeanProvider(CaptureIdGenerator.class), customers, verifications,
                empty.getBeanProvider(AuthorizationIdGenerator.class), empty.getBeanProvider(MockVerificationTokenVerifier.class),
                new PspAuthorizationProperties(Duration.ofDays(7)));
        // When
        Throwable failure = Assertions.catchThrowable(() -> unavailable.authorize(CUSTOMER, METHOD, ATTEMPT, AMOUNT, TOKEN, KEY));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalStateException.class).hasMessage("PSP write operation unavailable");
        Mockito.verifyNoInteractions(customers, verifications, authorizations, operations, generator, verifier);
    }

    private Authorization authorize() {
        return service.authorize(CUSTOMER, METHOD, ATTEMPT, AMOUNT, TOKEN, KEY);
    }

    private void prepareAcceptance(MockInstrumentCode code) {
        Mockito.when(customers.findForUpdateByMerchantIdAndId(MERCHANT, CUSTOMER)).thenReturn(Optional.of(customer(code)));
        Mockito.when(verifier.identify(TOKEN)).thenReturn(VERIFICATION);
        Mockito.when(verifications.findForUpdateByIdAndPaymentMethodId(VERIFICATION, METHOD))
                .thenReturn(Optional.of(VERIFICATION_RECORD));
        Mockito.when(verifier.matches(TOKEN, MERCHANT, CUSTOMER, METHOD, VERIFICATION_RECORD)).thenReturn(true);
        Mockito.when(generator.generate()).thenReturn(AUTHORIZATION);
    }

    private static PaymentCustomer customer(MockInstrumentCode code) {
        return PaymentCustomer.register(CUSTOMER, MERCHANT, new MerchantCustomerReference(uuid(6)))
                .registerPaymentMethod(METHOD, code, NOW.minusSeconds(60));
    }

    private OperationDigest keyHash() {
        return digester.keyHash(MERCHANT, PspOperationType.AUTHORIZE, KEY);
    }

    private PspOperation evidence() {
        return new PspOperation(MERCHANT, PspOperationType.AUTHORIZE, keyHash(),
                digester.authorizeInputHash(MERCHANT, CUSTOMER, METHOD, ATTEMPT, AMOUNT, TOKEN), AUTHORIZATION.value(), NOW);
    }

    private static UUID uuid(int number) {
        return new UUID(0x018f000000007000L, 0x8000000000000000L + number);
    }

    private static void authenticate(String scope) {
        SecurityContextHolder.getContext().setAuthentication(new PspAuthentication(MERCHANT,
                List.of(new SimpleGrantedAuthority("SCOPE_" + scope))));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @EnableTransactionManagement
    static class TestConfiguration {
        @Bean AuthorizationRepository authorizations() { return Mockito.mock(AuthorizationRepository.class); }
        @Bean PaymentCustomerRepository customers() { return Mockito.mock(PaymentCustomerRepository.class); }
        @Bean MockVerificationRepository verifications() { return Mockito.mock(MockVerificationRepository.class); }
        @Bean PspOperationRepository operations() { return Mockito.mock(PspOperationRepository.class); }
        @Bean AuthorizationIdGenerator generator() { return Mockito.mock(AuthorizationIdGenerator.class); }
        @Bean MockVerificationTokenVerifier verifier() { return Mockito.mock(MockVerificationTokenVerifier.class); }
        @Bean PlatformTransactionManager transactionManager() { return Mockito.mock(PlatformTransactionManager.class); }
        @Bean PspOperationDigester digester() {
            return new HmacPspOperationDigester(HexFormat.of().parseHex(
                    "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"));
        }
        @Bean AuthorizationApplicationService service(AuthorizationRepository authorizations, PaymentCustomerRepository customers,
                MockVerificationRepository verifications, PspOperationRepository operations, ObjectProvider<PspOperationDigester> digester,
                ObjectProvider<CaptureIdGenerator> captureIdGenerator, ObjectProvider<AuthorizationIdGenerator> generator,
                ObjectProvider<MockVerificationTokenVerifier> verifier) {
            return new AuthorizationApplicationService(authorizations, Clock.fixed(NOW, ZoneOffset.UTC), operations, digester,
                    captureIdGenerator, customers, verifications, generator, verifier, new PspAuthorizationProperties(Duration.ofDays(7)));
        }
    }
}
