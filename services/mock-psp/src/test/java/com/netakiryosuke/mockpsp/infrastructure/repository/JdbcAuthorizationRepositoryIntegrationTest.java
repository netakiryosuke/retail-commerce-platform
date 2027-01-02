package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.application.port.AuthorizationIdGenerator;
import com.netakiryosuke.mockpsp.application.port.MockVerificationTokenVerifier;
import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.configuration.PspAuthorizationProperties;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MockVerificationToken;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import com.netakiryosuke.mockpsp.infrastructure.dao.PaymentCustomerReadDao;
import com.netakiryosuke.mockpsp.infrastructure.security.HmacPspOperationDigester;
import com.netakiryosuke.mockpsp.test.support.GuardedPspFixtureDataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "MOCK_PSP_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcAuthorizationRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Duration VALIDITY = Duration.ofSeconds(60);
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);
    private NamedParameterJdbcTemplate jdbcTemplate;
    private AuthorizationRepository authorizationRepository;
    private PspOperationRepository operationRepository;
    private TransactionTemplate transactions;
    private PaymentCustomerRepository customerRepository;
    private MockVerificationRepository verificationRepository;
    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        openContext(NOW, Duration.ofDays(7));
    }

    private void openContext(Instant now, Duration validity) {
        Assertions.assertThat(System.getenv("MOCK_PSP_JDBC_TEST_ISOLATED")).isEqualTo("true");
        GuardedPspFixtureDataSource dataSource = GuardedPspFixtureDataSource.create(
                System.getenv("MOCK_PSP_JDBC_TEST_URL"),
                System.getenv("MOCK_PSP_JDBC_TEST_USER"),
                System.getenv("MOCK_PSP_JDBC_TEST_PASSWORD"),
                System.getenv("MOCK_PSP_JDBC_TEST_MARKER"));
        jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> dataSource);
        context.registerBean(JdbcClient.class, () -> JdbcClient.create(dataSource));
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
        context.registerBean(Clock.class, () -> Clock.fixed(now, ZoneOffset.UTC));
        context.registerBean(PspAuthorizationProperties.class, () -> new PspAuthorizationProperties(validity));
        context.registerBean(PspOperationDigester.class, () -> new HmacPspOperationDigester(HexFormat.of().parseHex(
                "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")));
        context.registerBean(AuthorizationIdGenerator.class, () -> Mockito.mock(AuthorizationIdGenerator.class));
        context.registerBean(MockVerificationTokenVerifier.class, () -> Mockito.mock(MockVerificationTokenVerifier.class));
        context.register(AuthorizationApplicationService.class);
        context.register(TransactionConfiguration.class, JdbcAuthorizationRepository.class, JdbcPspOperationRepository.class,
                JdbcPaymentCustomerRepository.class, JdbcMockVerificationRepository.class, PaymentCustomerReadDao.class);
        context.refresh();
        authorizationRepository = context.getBean(AuthorizationRepository.class);
        operationRepository = context.getBean(PspOperationRepository.class);
        customerRepository = context.getBean(PaymentCustomerRepository.class);
        verificationRepository = context.getBean(MockVerificationRepository.class);
        transactions = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactions.setTimeout(20);
    }

    @AfterEach
    void closeContext() {
        if (context != null) {
            context.close();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableMethodSecurity
    static class TransactionConfiguration {}

    @Test
    @DisplayName("UC08は確認消費と与信をコミットし同一キー再送を再消費なしで解決する")
    void applicationAuthorizeCommitsAndReplays() {
        // Given
        Fixture fixture = transactions.execute(transaction -> seed());
        PspAuthentication authentication = Mockito.mock(PspAuthentication.class);
        Mockito.when(authentication.isAuthenticated()).thenReturn(true);
        Mockito.when(authentication.getPrincipal()).thenReturn(fixture.merchantId());
        Mockito.doReturn(List.of(new SimpleGrantedAuthority("SCOPE_psp.authorize"))).when(authentication).getAuthorities();
        SecurityContextHolder.getContext().setAuthentication(authentication);
        AuthorizationApplicationService service = context.getBean(AuthorizationApplicationService.class);
        AuthorizationIdGenerator generator = context.getBean(AuthorizationIdGenerator.class);
        MockVerificationTokenVerifier verifier = context.getBean(MockVerificationTokenVerifier.class);
        MockVerificationToken token = new MockVerificationToken("fixture-verification");
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        Mockito.when(generator.generate()).thenReturn(fixture.authorizationId());
        Mockito.when(verifier.identify(token)).thenReturn(fixture.verification().id());
        Mockito.when(verifier.matches(token, fixture.merchantId(), fixture.paymentCustomer().id(),
                fixture.verification().paymentMethodId(), fixture.verification())).thenReturn(true);
        // When・Then
        try {
            Authorization first = service.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                    fixture.merchantAttemptId(), AMOUNT, token, key);
            Assertions.assertThat(first.state()).isEqualTo(AuthorizationState.AUTHORIZED);
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                    fixture.authorizationId())).contains(first);
            Assertions.assertThat(verificationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.verification().id()))
                    .contains(fixture.verification().consume(fixture.verification().paymentMethodId(), NOW));
            Assertions.assertThat(service.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                    fixture.merchantAttemptId(), AMOUNT, token, key)).isEqualTo(first);
            Assertions.assertThatThrownBy(() -> service.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                    fixture.merchantAttemptId(), AMOUNT, token, new IdempotencyKey("fixture-key-123457")))
                    .isInstanceOf(IllegalStateException.class);
            Mockito.verify(generator).generate();
            Mockito.verify(verifier).identify(token);
            closeContext();
            openContext(first.expiresAt(), Duration.ofDays(1));
            AuthorizationApplicationService restarted = context.getBean(AuthorizationApplicationService.class);
            Authorization replay = restarted.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                    fixture.merchantAttemptId(), AMOUNT, token, key);
            Assertions.assertThat(replay.state()).isEqualTo(AuthorizationState.EXPIRED);
            Assertions.assertThat(replay.decision()).isEqualTo(first.decision());
            Assertions.assertThat(replay.expiresAt()).isEqualTo(first.expiresAt());
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                    fixture.authorizationId())).contains(first);
            Mockito.verifyNoInteractions(context.getBean(AuthorizationIdGenerator.class), context.getBean(MockVerificationTokenVerifier.class));
            authenticateAuthorize("other-merchant");
            Assertions.assertThatThrownBy(() -> restarted.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                    fixture.merchantAttemptId(), AMOUNT, token, key)).hasMessage("Payment customer not found");
        } finally {
            SecurityContextHolder.clearContext();
            removeFixture(fixture);
        }
    }

    @Test
    @DisplayName("同じ顧客の同一キー並行再送は行ロック後に初回結果を返し再消費しない")
    void applicationAuthorizeConcurrentReplay() throws Exception {
        // Given
        Fixture fixture = transactions.execute(transaction -> seed());
        MockVerificationToken token = new MockVerificationToken("fixture-verification");
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        AuthorizationApplicationService service = context.getBean(AuthorizationApplicationService.class);
        AuthorizationIdGenerator generator = context.getBean(AuthorizationIdGenerator.class);
        MockVerificationTokenVerifier verifier = context.getBean(MockVerificationTokenVerifier.class);
        Mockito.when(generator.generate()).thenReturn(fixture.authorizationId());
        stubVerification(verifier, fixture, token);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contenderStarted = new CountDownLatch(1);
        AtomicInteger winnerPid = new AtomicInteger();
        AtomicInteger contenderPid = new AtomicInteger();
        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Authorization> winning = executor.submit(() -> {
                authenticateAuthorize(fixture.merchantId());
                try {
                    return transactions.execute(transaction -> {
                        winnerPid.set(currentPid());
                        Authorization result = service.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                                fixture.merchantAttemptId(), AMOUNT, token, key);
                        claimed.countDown();
                        await(allowCommit);
                        return result;
                    });
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            try {
                await(claimed);
                Future<Authorization> replaying = executor.submit(() -> {
                    authenticateAuthorize(fixture.merchantId());
                    try {
                        return transactions.execute(transaction -> {
                            contenderPid.set(currentPid());
                            contenderStarted.countDown();
                            return service.authorize(fixture.paymentCustomer().id(), fixture.verification().paymentMethodId(),
                                    fixture.merchantAttemptId(), AMOUNT, token, key);
                        });
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                await(contenderStarted);
                awaitBlockedTransaction(winnerPid.get(), contenderPid.get());
                allowCommit.countDown();
                Authorization first = winning.get(15, TimeUnit.SECONDS);
                Assertions.assertThat(replaying.get(15, TimeUnit.SECONDS)).isEqualTo(first);
                Assertions.assertThat(verificationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.verification().id()))
                        .contains(fixture.verification().consume(fixture.verification().paymentMethodId(), NOW));
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId()))
                        .contains(first);
                Mockito.verify(generator).generate();
                Mockito.verify(verifier).identify(token);
                Assertions.assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM mock_psp.psp_operations WHERE merchant_id = :merchantId",
                        Map.of("merchantId", fixture.merchantId()), Integer.class)).isEqualTo(1);
            } finally {
                allowCommit.countDown();
            }
        } finally {
            removeFixture(fixture);
        }
    }

    @Test
    @DisplayName("別顧客の同一キー並行受付競合は敗者の確認消費・与信・操作をすべてロールバックする")
    void applicationAuthorizeRollsBackConcurrentKeyCollision() throws Exception {
        // Given
        List<Fixture> fixtures = transactions.execute(transaction -> {
            Fixture winner = seed();
            return List.of(winner, seed(MockInstrumentCode.MOCK_VISA, winner.merchantId()));
        });
        Fixture winner = fixtures.getFirst();
        Fixture contender = fixtures.getLast();
        MockVerificationToken winningToken = new MockVerificationToken("fixture-verification-winner");
        MockVerificationToken losingToken = new MockVerificationToken("fixture-verification-loser");
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        AuthorizationApplicationService service = context.getBean(AuthorizationApplicationService.class);
        AuthorizationIdGenerator generator = context.getBean(AuthorizationIdGenerator.class);
        MockVerificationTokenVerifier verifier = context.getBean(MockVerificationTokenVerifier.class);
        Mockito.when(generator.generate()).thenReturn(winner.authorizationId(), contender.authorizationId());
        stubVerification(verifier, winner, winningToken);
        stubVerification(verifier, contender, losingToken);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contenderStarted = new CountDownLatch(1);
        AtomicInteger winnerPid = new AtomicInteger();
        AtomicInteger contenderPid = new AtomicInteger();
        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winning = executor.submit(() -> {
                authenticateAuthorize(winner.merchantId());
                try {
                    transactions.executeWithoutResult(transaction -> {
                        winnerPid.set(currentPid());
                        service.authorize(winner.paymentCustomer().id(), winner.verification().paymentMethodId(),
                                winner.merchantAttemptId(), AMOUNT, winningToken, key);
                        claimed.countDown();
                        await(allowCommit);
                    });
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            try {
                await(claimed);
                Future<?> losing = executor.submit(() -> {
                    authenticateAuthorize(contender.merchantId());
                    try {
                        Assertions.assertThatThrownBy(() -> transactions.executeWithoutResult(transaction -> {
                            contenderPid.set(currentPid());
                            contenderStarted.countDown();
                            service.authorize(contender.paymentCustomer().id(), contender.verification().paymentMethodId(),
                                    contender.merchantAttemptId(), AMOUNT, losingToken, key);
                        })).isInstanceOf(IllegalStateException.class).hasMessage("PSP write state conflict");
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                await(contenderStarted);
                awaitBlockedTransaction(winnerPid.get(), contenderPid.get());
                allowCommit.countDown();
                winning.get(15, TimeUnit.SECONDS);
                losing.get(15, TimeUnit.SECONDS);
                Assertions.assertThat(verificationRepository.findByMerchantIdAndId(contender.merchantId(),
                        contender.verification().id())).contains(contender.verification());
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndMerchantAttemptId(contender.merchantId(),
                        contender.merchantAttemptId())).isEmpty();
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(contender.merchantId(),
                        contender.authorizationId())).isEmpty();
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(winner.merchantId(),
                        winner.authorizationId()).orElseThrow().state()).isEqualTo(AuthorizationState.AUTHORIZED);
                PspOperationDigester digester = context.getBean(PspOperationDigester.class);
                Assertions.assertThat(operationRepository.findByMerchantIdAndOperationAndKeyHash(winner.merchantId(),
                        PspOperationType.AUTHORIZE, digester.keyHash(winner.merchantId(), PspOperationType.AUTHORIZE, key)))
                        .contains(new PspOperation(winner.merchantId(), PspOperationType.AUTHORIZE,
                                digester.keyHash(winner.merchantId(), PspOperationType.AUTHORIZE, key),
                                digester.authorizeInputHash(winner.merchantId(), winner.paymentCustomer().id(),
                                        winner.verification().paymentMethodId(), winner.merchantAttemptId(), AMOUNT, winningToken),
                                winner.authorizationId().value(), NOW));
                Assertions.assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM mock_psp.psp_operations WHERE merchant_id = :merchantId",
                        Map.of("merchantId", winner.merchantId()), Integer.class)).isEqualTo(1);
            } finally {
                allowCommit.countDown();
            }
        } finally {
            transactions.executeWithoutResult(transaction -> {
                jdbcTemplate.update("DELETE FROM mock_psp.psp_operations WHERE merchant_id = :merchantId",
                        Map.of("merchantId", winner.merchantId()));
                for (Fixture fixture : fixtures) {
                    jdbcTemplate.update("DELETE FROM mock_psp.authorizations WHERE id = :id",
                            Map.of("id", fixture.authorizationId().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.mock_verifications WHERE id = :id",
                            Map.of("id", fixture.verification().id().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.payment_methods WHERE id = :id",
                            Map.of("id", fixture.verification().paymentMethodId().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.payment_customers WHERE id = :id",
                            Map.of("id", fixture.paymentCustomer().id().value()));
                }
            });
        }
    }

    @Test
    @DisplayName("確認tokenの期限ちょうどの新規受付は消費・与信・操作を保存しない")
    void applicationAuthorizeRejectsVerificationAtExpiry() {
        // Given
        Fixture fixture = transactions.execute(transaction -> seed());
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        MockVerificationToken token = new MockVerificationToken("fixture-verification");
        closeContext();
        openContext(fixture.verification().expiresAt(), Duration.ofDays(7));
        authenticateAuthorize(fixture.merchantId());
        Mockito.when(context.getBean(AuthorizationIdGenerator.class).generate()).thenReturn(fixture.authorizationId());
        stubVerification(context.getBean(MockVerificationTokenVerifier.class), fixture, token);
        // When・Then
        try {
            AuthorizationApplicationService service = context.getBean(AuthorizationApplicationService.class);
            Assertions.assertThatThrownBy(() -> service.authorize(fixture.paymentCustomer().id(),
                    fixture.verification().paymentMethodId(), fixture.merchantAttemptId(), AMOUNT, token, key))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Mock verification is not usable");
            Assertions.assertThat(verificationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.verification().id()))
                    .contains(fixture.verification());
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId()))
                    .isEmpty();
            PspOperationDigester digester = context.getBean(PspOperationDigester.class);
            Assertions.assertThat(operationRepository.findByMerchantIdAndOperationAndKeyHash(fixture.merchantId(),
                    PspOperationType.AUTHORIZE, digester.keyHash(fixture.merchantId(), PspOperationType.AUTHORIZE, key))).isEmpty();
        } finally {
            SecurityContextHolder.clearContext();
            transactions.executeWithoutResult(transaction -> {
                jdbcTemplate.update("DELETE FROM mock_psp.mock_verifications WHERE id = :id",
                        Map.of("id", fixture.verification().id().value()));
                jdbcTemplate.update("DELETE FROM mock_psp.payment_methods WHERE id = :id",
                        Map.of("id", fixture.verification().paymentMethodId().value()));
                jdbcTemplate.update("DELETE FROM mock_psp.payment_customers WHERE id = :id",
                        Map.of("id", fixture.paymentCustomer().id().value()));
            });
        }
    }

    private static void authenticateAuthorize(String merchantId) {
        PspAuthentication authentication = Mockito.mock(PspAuthentication.class);
        Mockito.when(authentication.isAuthenticated()).thenReturn(true);
        Mockito.when(authentication.getPrincipal()).thenReturn(merchantId);
        Mockito.doReturn(List.of(new SimpleGrantedAuthority("SCOPE_psp.authorize"))).when(authentication).getAuthorities();
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static void stubVerification(MockVerificationTokenVerifier verifier, Fixture fixture, MockVerificationToken token) {
        Mockito.when(verifier.identify(token)).thenReturn(fixture.verification().id());
        Mockito.when(verifier.matches(token, fixture.merchantId(), fixture.paymentCustomer().id(),
                fixture.verification().paymentMethodId(), fixture.verification())).thenReturn(true);
    }

    @Test
    @DisplayName("顧客IDと参照から同一商店の顧客集約だけを復元し手段なしも保持する")
    void readsCustomerByIdAndReference() {
        // Given
        PaymentCustomerId emptyId = new PaymentCustomerId(newUuidV7());
        MerchantCustomerReference sharedReference = new MerchantCustomerReference(UUID.randomUUID());
        // When
        CustomerLookup result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                PaymentCustomer original = fixture.paymentCustomer();
                PaymentMethodId secondId = new PaymentMethodId(newUuidV7());
                PaymentMethod second = PaymentMethod.register(secondId, original.id(), MockInstrumentCode.MOCK_VISA, NOW);
                jdbcTemplate.update("""
                        INSERT INTO mock_psp.payment_methods
                            (id, customer_id, mock_instrument_code, state, brand, last_four, created_at)
                        VALUES (:methodId, :customerId, 'MOCK_VISA', 'INACTIVE', :brand, :lastFour, :createdAt)
                        """, Map.of("methodId", secondId.value(), "customerId", original.id().value(),
                        "brand", second.brand(), "lastFour", second.lastFour(), "createdAt", NOW.atOffset(ZoneOffset.UTC)));
                jdbcTemplate.update("""
                        INSERT INTO mock_psp.payment_customers (id, merchant_id, merchant_reference)
                        VALUES (:id, :merchant, :reference)
                        """, Map.of("id", emptyId.value(), "merchant", original.merchantId(), "reference", sharedReference.value()));
                PaymentCustomerId foreignId = new PaymentCustomerId(newUuidV7());
                jdbcTemplate.update("""
                        INSERT INTO mock_psp.payment_customers (id, merchant_id, merchant_reference)
                        VALUES (:id, :merchant, :reference)
                        """, Map.of("id", foreignId.value(), "merchant", "other-merchant", "reference", sharedReference.value()));
                PaymentCustomer byId = customerRepository.findByMerchantIdAndId(original.merchantId(), original.id()).orElseThrow();
                PaymentCustomer byReference = customerRepository.findByMerchantIdAndMerchantCustomerReference(
                        original.merchantId(), original.merchantCustomerReference()).orElseThrow();
                PaymentCustomer empty = customerRepository.findByMerchantIdAndMerchantCustomerReference(original.merchantId(),
                        sharedReference).orElseThrow();
                boolean foreignMissing = customerRepository.findByMerchantIdAndId(original.merchantId(), foreignId).isEmpty();
                boolean foreignReferenceMissing = customerRepository.findByMerchantIdAndMerchantCustomerReference(
                        "other-merchant", original.merchantCustomerReference()).isEmpty();
                return new CustomerLookup(byId, byReference, empty, foreignMissing, foreignReferenceMissing,
                        original.paymentMethods().getFirst().id(), secondId);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.byId()).isEqualTo(result.byReference());
        Assertions.assertThat(result.byId().paymentMethods()).extracting(PaymentMethod::id)
                .containsExactlyInAnyOrder(result.firstId(), result.secondId());
        Assertions.assertThat(result.byId().paymentMethods()).extracting(PaymentMethod::state)
                .containsExactlyInAnyOrder(PaymentMethodState.ACTIVE, PaymentMethodState.INACTIVE);
        Assertions.assertThat(result.empty().id()).isEqualTo(emptyId);
        Assertions.assertThat(result.empty().paymentMethods()).isEmpty();
        Assertions.assertThat(result.foreignMissing()).isTrue();
        Assertions.assertThat(result.foreignReferenceMissing()).isTrue();
    }

    @Test
    @DisplayName("確認状態照会は商店と確認IDを厳密に照合し元手段・使用状態を復元する")
    void readsVerificationByMerchantAndId() {
        // Given
        VerificationId missingId = new VerificationId(newUuidV7());
        // When
        VerificationLookup result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                Fixture otherCustomer = seed(MockInstrumentCode.MOCK_VISA, fixture.merchantId());
                Fixture foreign = seed();
                MockVerification unused = verificationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.verification().id()).orElseThrow();
                MockVerification other = verificationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        otherCustomer.verification().id()).orElseThrow();
                MockVerification consumed = fixture.verification().consume(fixture.verification().paymentMethodId(), NOW);
                verificationRepository.save(consumed);
                MockVerification used = verificationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.verification().id()).orElseThrow();
                boolean foreignAbsent = verificationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        foreign.verification().id()).isEmpty();
                boolean reverseAbsent = verificationRepository.findByMerchantIdAndId(foreign.merchantId(),
                        fixture.verification().id()).isEmpty();
                boolean missing = verificationRepository.findByMerchantIdAndId(fixture.merchantId(), missingId).isEmpty();
                return new VerificationLookup(fixture.verification(), otherCustomer.verification(),
                        unused, other, consumed, used, foreignAbsent, reverseAbsent, missing);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.unused()).isEqualTo(result.expected());
        Assertions.assertThat(result.unused().usedAt()).isNull();
        Assertions.assertThat(result.other()).isEqualTo(result.expectedOther());
        Assertions.assertThat(result.other().paymentMethodId()).isNotEqualTo(result.unused().paymentMethodId());
        Assertions.assertThat(result.used()).isEqualTo(result.consumed());
        Assertions.assertThat(result.used().usedAt()).isEqualTo(NOW);
        Assertions.assertThat(result.foreignAbsent()).isTrue();
        Assertions.assertThat(result.reverseAbsent()).isTrue();
        Assertions.assertThat(result.missing()).isTrue();
    }

    @Test
    @DisplayName("遅延与信の予定期限と確認消費時刻・操作結果参照を同一TXで保存復元する")
    void roundTripsPendingAuthorizationAndReplay() {
        // Given
        Instant effectiveAt = NOW.plusSeconds(10);
        // When
        PendingRoundTrip result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance acceptance = accept(fixture, effectiveAt);
                PspOperation authorizationOperation = operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW);
                saveAcceptance(acceptance, authorizationOperation);
                Authorization restored = authorizationRepository.findByMerchantIdAndMerchantAttemptId(
                        fixture.merchantId(), fixture.merchantAttemptId()).orElseThrow();
                PspOperation replay = operationRepository.findByMerchantIdAndOperationAndKeyHash(fixture.merchantId(), PspOperationType.AUTHORIZE,
                        authorizationOperation.keyHash()).orElseThrow();
                OffsetDateTime usedAt = jdbcTemplate.queryForObject("""
                        SELECT used_at FROM mock_psp.mock_verifications WHERE id = :verificationId
                        """, Map.of("verificationId", fixture.verification().id().value()), OffsetDateTime.class);
                return new PendingRoundTrip(acceptance.authorization(), restored, replay, authorizationOperation,
                        usedAt.toInstant(), authorizationRepository.findByMerchantIdAndId("other-merchant", fixture.authorizationId()).isEmpty());
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.restored()).isEqualTo(result.accepted());
        Assertions.assertThat(result.restored().expiresAt()).isNull();
        Assertions.assertThat(result.restored().decision().plannedExpiresAt()).isEqualTo(effectiveAt.plus(VALIDITY));
        Assertions.assertThat(result.usedAt()).isEqualTo(NOW);
        Assertions.assertThat(result.replay().replay(result.accepted().merchantId(), PspOperationType.AUTHORIZE,
                result.originalOperation().keyHash(), result.originalOperation().inputHash()))
                .isEqualTo(result.accepted().id().value());
        Assertions.assertThat(result.foreignAuthorizationAbsent()).isTrue();
    }

    @Test
    @DisplayName("消費済み確認を再消費できず異なる商店から顧客集約を取得できない")
    void rejectsSecondConsumptionAndForeignMerchant() {
        // Given
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance accepted = accept(fixture, NOW);
                saveAcceptance(accepted, operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                MockVerification stored = verificationRepository.findForUpdateByIdAndPaymentMethodId(
                        fixture.verification().id(), fixture.verification().paymentMethodId()).orElseThrow();
                Assertions.assertThatThrownBy(() -> stored.consume(stored.paymentMethodId(), NOW))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThatThrownBy(() -> verificationRepository.save(accepted.consumedVerification()))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThat(customerRepository.findForUpdateByMerchantIdAndId("other-merchant",
                        fixture.paymentCustomer().id())).isEmpty();
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId("other-merchant",
                        fixture.authorizationId())).isEmpty();
                Authorization foreign = new Authorization(new AuthorizationId(newUuidV7()),
                        accepted.authorization().paymentMethodId(), "other-merchant", new MerchantAttemptId(UUID.randomUUID()),
                        AMOUNT, accepted.authorization().state(), accepted.authorization().decision(),
                        accepted.authorization().expiresAt(), 0, null, null);
                Assertions.assertThatThrownBy(() -> authorizationRepository.save(foreign))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId())).contains(accepted.authorization());
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("期限内captureの受付時刻を復元し、期限後の遅延成功と版更新を保持する")
    void persistsCaptureClaimAndLateCompletion() {
        // Given
        Instant claimedAt = NOW.plus(VALIDITY).minus(1, ChronoUnit.MICROS);
        Instant completedAt = NOW.plus(VALIDITY).plusSeconds(10);
        CaptureId captureId = new CaptureId(newUuidV7());
        // When
        CaptureRoundTrip result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                Authorization initial = insertAuthorized(fixture);
                Authorization pending = initial.beginCapture(captureId, AMOUNT, succeededAt(completedAt), claimedAt);
                authorizationRepository.save(pending);
                operationRepository.save(operation(fixture, PspOperationType.CAPTURE, captureId.value(), claimedAt));
                Authorization restored = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Authorization completed = restored.resolve(completedAt);
                authorizationRepository.save(completed);
                Authorization saved = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Throwable staleUpdate = Assertions.catchThrowable(
                        () -> authorizationRepository.save(pending));
                return new CaptureRoundTrip(restored, saved, staleUpdate);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.restored().capture().acceptedAt()).isEqualTo(claimedAt);
        Assertions.assertThat(result.saved().state()).isEqualTo(AuthorizationState.CAPTURED);
        Assertions.assertThat(result.saved().capture().completedAt()).isEqualTo(completedAt);
        Assertions.assertThat(result.saved().capture().acceptedAt()).isEqualTo(claimedAt);
        Assertions.assertThat(result.staleUpdate()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("売上確定IDから同一商店の与信集約のみ復元し受付証跡の欠落を拒否する")
    void restoresAuthorizationByCaptureId() {
        // Given
        Instant claimedAt = NOW.plus(VALIDITY).minus(1, ChronoUnit.MICROS);
        Instant completedAt = NOW.plus(VALIDITY).plusSeconds(10);
        CaptureId captureId = new CaptureId(newUuidV7());
        CaptureId missingId = new CaptureId(newUuidV7());
        // When
        CaptureLookup result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                Authorization initial = insertAuthorized(fixture);
                Authorization pending = initial.beginCapture(captureId, AMOUNT, succeededAt(completedAt), claimedAt);
                authorizationRepository.save(pending);
                operationRepository.save(operation(fixture, PspOperationType.CAPTURE, captureId.value(), claimedAt));
                Authorization observed = authorizationRepository.findByMerchantIdAndCaptureId(fixture.merchantId(),
                        captureId).orElseThrow();
                authorizationRepository.save(observed.resolve(completedAt));
                Authorization saved = authorizationRepository.findByMerchantIdAndCaptureId(fixture.merchantId(),
                        captureId).orElseThrow();
                boolean missing = authorizationRepository.findByMerchantIdAndCaptureId(fixture.merchantId(),
                        missingId).isEmpty();
                boolean foreign = authorizationRepository.findByMerchantIdAndCaptureId("other-merchant", captureId).isEmpty();
                int corrupted = jdbcTemplate.update("""
                        UPDATE mock_psp.psp_operations SET merchant_id = :otherMerchant
                        WHERE merchant_id = :merchantId AND operation = 'CAPTURE' AND result_ref = :resultReference
                        """, Map.of("merchantId", fixture.merchantId(), "otherMerchant", "unrelated-merchant",
                        "resultReference", captureId.value().toString()));
                Throwable invalidEvidence = Assertions.catchThrowable(() -> authorizationRepository
                        .findByMerchantIdAndCaptureId(fixture.merchantId(), captureId));
                return new CaptureLookup(pending, observed, saved, missing, foreign, corrupted, invalidEvidence);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.observed()).isEqualTo(result.pending());
        Assertions.assertThat(result.saved()).isEqualTo(result.pending().resolve(completedAt));
        Assertions.assertThat(result.saved().capture().acceptedAt()).isEqualTo(claimedAt);
        Assertions.assertThat(result.missing()).isTrue();
        Assertions.assertThat(result.foreign()).isTrue();
        Assertions.assertThat(result.corrupted()).isEqualTo(1);
        Assertions.assertThat(result.invalidEvidence()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("同じ与信でcaptureとvoidを並行受付しても先に確定した一方だけが保存される")
    void serializesCaptureAndVoidClaims() throws Exception {
        // Given
        Fixture fixture = transactions.execute(transaction -> {
            Fixture seeded = seed();
            insertAuthorized(seeded);
            return seeded;
        });
        CaptureId captureId = new CaptureId(newUuidV7());
        // When
        Authorization result = runCaptureVoidRace(fixture, captureId);
        // Then
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.CAPTURE_PENDING);
        Assertions.assertThat(result.capture().id()).isEqualTo(captureId);
        Assertions.assertThat(result.authorizationVoid()).isNull();
    }

    @Test
    @DisplayName("Domainは期限前に失効せず、Repositoryは版を飛ばした更新を拒否する")
    void rejectsArbitraryReplacement() {
        // Given
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                Authorization initial = insertAuthorized(fixture);
                Assertions.assertThat(initial.resolve(NOW)).isEqualTo(initial);
                Authorization skippedVersion = new Authorization(initial.id(), initial.paymentMethodId(), initial.merchantId(),
                        initial.merchantAttemptId(), initial.amount(), AuthorizationState.EXPIRED, initial.decision(),
                        NOW.plus(VALIDITY), initial.version() + 2, null, null);
                Assertions.assertThatThrownBy(() -> authorizationRepository.save(skippedVersion))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId())).contains(initial);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("UC11のコミット後再送は同一取消で、別キーはDB状態を変更しない")
    void applicationVoidCommitsAndReplays() {
        // Given
        Fixture fixture = transactions.execute(transaction -> {
            Fixture seeded = seed();
            insertAuthorized(seeded);
            return seeded;
        });
        PspAuthentication authentication = Mockito.mock(PspAuthentication.class);
        Mockito.when(authentication.isAuthenticated()).thenReturn(true);
        Mockito.when(authentication.getPrincipal()).thenReturn(fixture.merchantId());
        Mockito.doReturn(List.of(new SimpleGrantedAuthority("SCOPE_psp.void"))).when(authentication).getAuthorities();
        SecurityContextHolder.getContext().setAuthentication(authentication);
        AuthorizationApplicationService service = context.getBean(AuthorizationApplicationService.class);
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        // When・Then
        try {
            AuthorizationVoid first = service.voidAuthorization(fixture.authorizationId(), key);
            Authorization persisted = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                    fixture.authorizationId()).orElseThrow();
            Assertions.assertThat(persisted.state()).isEqualTo(AuthorizationState.VOIDED);
            Assertions.assertThat(persisted.authorizationVoid()).isEqualTo(first);
            Assertions.assertThat(service.voidAuthorization(fixture.authorizationId(), key)).isEqualTo(first);
            Assertions.assertThatThrownBy(() -> service.voidAuthorization(fixture.authorizationId(),
                    new IdempotencyKey("fixture-key-123457"))).isInstanceOf(IllegalStateException.class);
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                    fixture.authorizationId())).contains(persisted);
            PspOperationDigester digester = context.getBean(PspOperationDigester.class);
            Assertions.assertThat(operationRepository.findByMerchantIdAndOperationAndKeyHash(fixture.merchantId(),
                    PspOperationType.VOID, digester.keyHash(fixture.merchantId(), PspOperationType.VOID, key)))
                    .contains(new PspOperation(fixture.merchantId(), PspOperationType.VOID,
                            digester.keyHash(fixture.merchantId(), PspOperationType.VOID, key),
                            digester.voidInputHash(fixture.merchantId(), fixture.authorizationId()),
                            fixture.authorizationId().value(), NOW));
        } finally {
            SecurityContextHolder.clearContext();
            removeFixture(fixture);
        }
    }

    @Test
    @DisplayName("別与信の同一取消キー並行競合では敗者の取消行と版更新をロールバックする")
    void applicationVoidRollsBackConcurrentKeyCollision() throws Exception {
        // Given
        List<Fixture> fixtures = transactions.execute(transaction -> {
            Fixture winner = seed();
            Fixture contender = seed(MockInstrumentCode.MOCK_VISA, winner.merchantId());
            insertAuthorized(winner);
            saveAcceptance(accept(contender, NOW), new PspOperation(contender.merchantId(), PspOperationType.AUTHORIZE,
                    digest("c"), digest("d"), contender.authorizationId().value(), NOW));
            return List.of(winner, contender);
        });
        Fixture winner = fixtures.getFirst();
        Fixture contender = fixtures.getLast();
        Authorization original = authorizationRepository.findByMerchantIdAndId(contender.merchantId(),
                contender.authorizationId()).orElseThrow();
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        AuthorizationApplicationService service = context.getBean(AuthorizationApplicationService.class);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contenderStarted = new CountDownLatch(1);
        AtomicInteger winnerPid = new AtomicInteger();
        AtomicInteger contenderPid = new AtomicInteger();
        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winning = executor.submit(() -> {
                authenticateVoid(winner.merchantId());
                try {
                    transactions.executeWithoutResult(transaction -> {
                        winnerPid.set(currentPid());
                        service.voidAuthorization(winner.authorizationId(), key);
                        claimed.countDown();
                        await(allowCommit);
                    });
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            try {
                await(claimed);
                Future<?> losing = executor.submit(() -> {
                    authenticateVoid(contender.merchantId());
                    try {
                        Assertions.assertThatThrownBy(() -> transactions.executeWithoutResult(transaction -> {
                            contenderPid.set(currentPid());
                            contenderStarted.countDown();
                            service.voidAuthorization(contender.authorizationId(), key);
                        })).isInstanceOf(IllegalStateException.class).hasMessage("PSP write state conflict");
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                await(contenderStarted);
                awaitBlockedTransaction(winnerPid.get(), contenderPid.get());
                allowCommit.countDown();
                winning.get(15, TimeUnit.SECONDS);
                losing.get(15, TimeUnit.SECONDS);
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(contender.merchantId(),
                        contender.authorizationId())).contains(original);
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(winner.merchantId(),
                        winner.authorizationId()).orElseThrow().state()).isEqualTo(AuthorizationState.VOIDED);
                PspOperationDigester digester = context.getBean(PspOperationDigester.class);
                Assertions.assertThat(operationRepository.findByMerchantIdAndOperationAndKeyHash(winner.merchantId(),
                        PspOperationType.VOID, digester.keyHash(winner.merchantId(), PspOperationType.VOID, key)))
                        .contains(new PspOperation(winner.merchantId(), PspOperationType.VOID,
                                digester.keyHash(winner.merchantId(), PspOperationType.VOID, key),
                                digester.voidInputHash(winner.merchantId(), winner.authorizationId()),
                                winner.authorizationId().value(), NOW));
            } finally {
                allowCommit.countDown();
            }
        } finally {
            transactions.executeWithoutResult(transaction -> {
                jdbcTemplate.update("DELETE FROM mock_psp.psp_operations WHERE merchant_id = :merchantId",
                        Map.of("merchantId", winner.merchantId()));
                for (Fixture fixture : fixtures) {
                    jdbcTemplate.update("DELETE FROM mock_psp.authorization_voids WHERE authorization_id = :id",
                            Map.of("id", fixture.authorizationId().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.authorizations WHERE id = :id",
                            Map.of("id", fixture.authorizationId().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.mock_verifications WHERE id = :id",
                            Map.of("id", fixture.verification().id().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.payment_methods WHERE id = :id",
                            Map.of("id", fixture.verification().paymentMethodId().value()));
                    jdbcTemplate.update("DELETE FROM mock_psp.payment_customers WHERE id = :id",
                            Map.of("id", fixture.paymentCustomer().id().value()));
                }
            });
        }
    }

    @Test
    @DisplayName("期限ちょうどの取消不要成功は再起動後に同じ結果を返し他商店は読めない")
    void applicationVoidExpiryAndRestart() {
        // Given
        Fixture fixture = transactions.execute(transaction -> {
            Fixture seeded = seed();
            insertAuthorized(seeded);
            return seeded;
        });
        IdempotencyKey key = new IdempotencyKey("fixture-key-123456");
        Instant expiry = NOW.plus(VALIDITY);
        // When・Then
        try {
            closeContext();
            openContext(expiry, Duration.ofDays(7));
            authenticateVoid(fixture.merchantId());
            AuthorizationVoid first = context.getBean(AuthorizationApplicationService.class)
                    .voidAuthorization(fixture.authorizationId(), key);
            Assertions.assertThat(first.completedAt()).isEqualTo(expiry);
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                    fixture.authorizationId()).orElseThrow().state()).isEqualTo(AuthorizationState.EXPIRED);
            closeContext();
            openContext(expiry.plusSeconds(30), Duration.ofDays(7));
            AuthorizationApplicationService restarted = context.getBean(AuthorizationApplicationService.class);
            Assertions.assertThat(restarted.voidAuthorization(fixture.authorizationId(), key)).isEqualTo(first);
            authenticateVoid("other-merchant");
            Assertions.assertThatThrownBy(() -> restarted.voidAuthorization(fixture.authorizationId(), key))
                    .hasMessage("Authorization not found");
        } finally {
            SecurityContextHolder.clearContext();
            removeFixture(fixture);
        }
    }

    private static void authenticateVoid(String merchantId) {
        PspAuthentication authentication = Mockito.mock(PspAuthentication.class);
        Mockito.when(authentication.isAuthenticated()).thenReturn(true);
        Mockito.when(authentication.getPrincipal()).thenReturn(merchantId);
        Mockito.doReturn(List.of(new SimpleGrantedAuthority("SCOPE_psp.void"))).when(authentication).getAuthorities();
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @Test
    @DisplayName("voidの遅延確定を復元でき、同一商店の受付証跡がない履歴は拒否する")
    void validatesPersistedVoidClaimEvidence() {
        // Given
        Instant completion = NOW.plus(VALIDITY).plusSeconds(10);
        // When
        VoidRoundTrip result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                Authorization initial = insertAuthorized(fixture);
                Authorization pending = initial.beginVoid(succeededAt(completion), NOW);
                PspOperation voidOperation = operation(fixture, PspOperationType.VOID, fixture.authorizationId().value(), NOW);
                authorizationRepository.save(pending);
                operationRepository.save(voidOperation);
                Authorization restored = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Authorization completed = restored.resolve(completion);
                authorizationRepository.save(completed);
                Authorization saved = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                int corrupted = jdbcTemplate.update("""
                        UPDATE mock_psp.psp_operations SET merchant_id = :otherMerchant
                        WHERE merchant_id = :merchantId AND operation = 'VOID' AND result_ref = :resultReference
                        """, Map.of("merchantId", fixture.merchantId(), "otherMerchant", "unrelated-merchant",
                        "resultReference", fixture.authorizationId().value().toString()));
                Assertions.assertThat(corrupted).isEqualTo(1);
                Throwable missingEvidence = Assertions.catchThrowable(() -> authorizationRepository.findByMerchantIdAndId(
                        fixture.merchantId(), fixture.authorizationId()));
                Throwable foreignReplay = Assertions.catchThrowable(() -> operationRepository.findByMerchantIdAndOperationAndKeyHash(
                        "unrelated-merchant", PspOperationType.VOID, voidOperation.keyHash()));
                return new VoidRoundTrip(saved, missingEvidence, foreignReplay);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.saved().state()).isEqualTo(AuthorizationState.VOIDED);
        Assertions.assertThat(result.saved().authorizationVoid().completedAt()).isEqualTo(completion);
        Assertions.assertThat(result.missingEvidence()).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(result.foreignReplay()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("復元した拒否手段をDomainで成功与信にできず、拒否結果を保存復元する")
    void rejectsForgedSuccessForDeclineFixture() {
        // Given
        AuthorizationDecision declined = new AuthorizationDecision(AuthorizationOutcome.DECLINED, NOW, null, FailureCode.DECLINED);
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed(MockInstrumentCode.MOCK_DECLINE);
                Assertions.assertThatThrownBy(() -> accept(fixture, AuthorizationDecision.authorized(NOW, VALIDITY)))
                        .isInstanceOf(IllegalArgumentException.class);
                Assertions.assertThat(verificationUsedAt(fixture)).isNull();
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId())).isEmpty();
                AuthorizationAcceptance valid = accept(fixture, declined);
                PspOperation operation = operation(fixture, PspOperationType.AUTHORIZE, fixture.authorizationId().value(), NOW);
                saveAcceptance(valid, operation);
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId())).contains(valid.authorization());
                Assertions.assertThat(valid.authorization().state()).isEqualTo(AuthorizationState.DECLINED);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("確認の不変証跡不一致を保存時に拒否し、操作結果参照不整合は復元時に拒否する")
    void rejectsInvalidInitialAcceptanceEvidence() {
        // Given
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance accepted = accept(fixture, NOW);
                MockVerification consumed = accepted.consumedVerification();
                MockVerification forged = new MockVerification(consumed.id(), digest("c"), consumed.keyVersion(),
                        consumed.paymentMethodId(), consumed.expiresAt(), consumed.usedAt());
                Assertions.assertThatThrownBy(() -> verificationRepository.save(forged))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThat(verificationUsedAt(fixture)).isNull();
                PaymentCustomer customer = customerRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.paymentCustomer().id()).orElseThrow();
                Assertions.assertThatThrownBy(() -> Authorization.accept(new AuthorizationId(UUID.randomUUID()), customer,
                        fixture.merchantId(), fixture.verification().paymentMethodId(), fixture.merchantAttemptId(), AMOUNT,
                        fixture.verification(), AuthorizationDecision.authorized(NOW, VALIDITY), NOW))
                        .isInstanceOf(IllegalArgumentException.class);
                PspOperation valid = operation(fixture, PspOperationType.AUTHORIZE, fixture.authorizationId().value(), NOW);
                saveAcceptance(accepted, valid);
                jdbcTemplate.update("""
                        UPDATE mock_psp.psp_operations SET result_ref = :wrongReference
                        WHERE merchant_id = :merchantId AND operation = 'AUTHORIZE'
                        """, Map.of("wrongReference", newUuidV7().toString(), "merchantId", fixture.merchantId()));
                Assertions.assertThatThrownBy(() -> operationRepository.findByMerchantIdAndOperationAndKeyHash(
                        fixture.merchantId(), PspOperationType.AUTHORIZE, valid.keyHash()))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThatThrownBy(() -> authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId())).isInstanceOf(IllegalStateException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("同じTXで後段の操作履歴INSERTが失敗すると確認消費と与信もロールバックする")
    void rollsBackAcceptanceWhenOperationInsertFails() {
        // Given
        Fixture fixture = transactions.execute(transaction -> seed());
        // When・Then
        try {
            PspOperation invalidOperation = operation(fixture, PspOperationType.AUTHORIZE, fixture.authorizationId().value(), NOW);
            // 隔離fixtureで操作キーを衝突させ、操作履歴INSERTまで進んだ失敗を再現する。
            transactions.executeWithoutResult(transaction -> {
                jdbcTemplate.update("""
                        INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
                        VALUES (:merchantId, 'AUTHORIZE', :keyHash, :inputHash, :resultReference, :createdAt)
                        """, Map.of("merchantId", fixture.merchantId(), "keyHash", invalidOperation.keyHash().value(),
                        "inputHash", invalidOperation.inputHash().value(), "resultReference", UUID.randomUUID().toString(),
                        "createdAt", OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC)));
            });
            Assertions.assertThatThrownBy(() -> transactions.executeWithoutResult(transaction ->
                    saveAcceptance(accept(fixture, NOW), invalidOperation)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("PSP write state conflict");
            Assertions.assertThat(verificationUsedAt(fixture)).isNull();
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId())).isEmpty();
        } finally {
            transactions.executeWithoutResult(transaction -> {
                jdbcTemplate.update("DELETE FROM mock_psp.psp_operations WHERE merchant_id = :merchantId",
                        Map.of("merchantId", fixture.merchantId()));
                jdbcTemplate.update("DELETE FROM mock_psp.authorizations WHERE id = :authorizationId",
                        Map.of("authorizationId", fixture.authorizationId().value()));
                jdbcTemplate.update("DELETE FROM mock_psp.mock_verifications WHERE id = :verificationId",
                        Map.of("verificationId", fixture.verification().id().value()));
                jdbcTemplate.update("DELETE FROM mock_psp.payment_methods WHERE id = :paymentMethodId",
                        Map.of("paymentMethodId", fixture.verification().paymentMethodId().value()));
                jdbcTemplate.update("DELETE FROM mock_psp.payment_customers WHERE id = :paymentCustomerId",
                        Map.of("paymentCustomerId", fixture.paymentCustomer().id().value()));
            });
        }
    }

    @Test
    @DisplayName("capture操作キーINSERT競合では子取引と与信更新も同じTXでロールバックする")
    void rollsBackCaptureWhenOperationInsertFails() {
        // Given
        Fixture fixture = transactions.execute(transaction -> seed());
        CaptureId captureId = new CaptureId(newUuidV7());
        PspOperation captureOperation = operation(fixture, PspOperationType.CAPTURE, captureId.value(), NOW);
        // When・Then
        try {
            Authorization original = transactions.execute(transaction -> {
                Authorization authorization = insertAuthorized(fixture);
                jdbcTemplate.update("""
                        INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
                        VALUES (:merchantId, 'CAPTURE', :keyHash, :inputHash, :resultReference, :createdAt)
                        """, Map.of("merchantId", fixture.merchantId(), "keyHash", captureOperation.keyHash().value(),
                        "inputHash", captureOperation.inputHash().value(), "resultReference", UUID.randomUUID().toString(),
                        "createdAt", OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC)));
                return authorization;
            });
            Throwable conflict = Assertions.catchThrowable(() -> transactions.executeWithoutResult(transaction -> {
                Authorization locked = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Authorization updated = locked.beginCapture(captureId, AMOUNT, succeededAt(NOW), NOW);
                authorizationRepository.save(updated);
                operationRepository.save(captureOperation);
            }));
            Assertions.assertThat(conflict).isInstanceOf(IllegalStateException.class).hasMessage("PSP write state conflict");
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                    fixture.authorizationId())).contains(original);
            Assertions.assertThat(authorizationRepository.findByMerchantIdAndCaptureId(fixture.merchantId(), captureId))
                    .isEmpty();
        } finally {
            removeFixture(fixture);
        }
    }

    @Test
    @DisplayName("操作記録は同一商店の対応する取引に限定し、存在しない参照や別種別を保存しない")
    void rejectsOperationWithoutMatchingResult() {
        // Given
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                Authorization accepted = insertAuthorized(fixture);
                PspOperation wrongMerchant = new PspOperation("other-merchant", PspOperationType.AUTHORIZE,
                        digest("c"), digest("d"), accepted.id().value(), NOW);
                PspOperation unknown = new PspOperation(fixture.merchantId(), PspOperationType.AUTHORIZE,
                        digest("c"), digest("d"), newUuidV7(), NOW);
                PspOperation wrongType = new PspOperation(fixture.merchantId(), PspOperationType.CAPTURE,
                        digest("c"), digest("d"), accepted.id().value(), NOW);
                PspOperation missingVoid = new PspOperation(fixture.merchantId(), PspOperationType.VOID,
                        digest("c"), digest("d"), accepted.id().value(), NOW);
                for (PspOperation invalid : List.of(wrongMerchant, unknown, wrongType, missingVoid)) {
                    Assertions.assertThatThrownBy(() -> operationRepository.save(invalid))
                            .isInstanceOf(IllegalStateException.class);
                    Assertions.assertThat(operationRepository.findByMerchantIdAndOperationAndKeyHash(
                            invalid.merchantId(), invalid.operation(), invalid.keyHash())).isEmpty();
                }
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId())).contains(accepted);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("トランザクションなしではRepositoryのロックと書込みを開始しない")
    void rejectsCallsWithoutTransaction() {
        // Given
        Fixture fixture = transactions.execute(transaction -> {
            Fixture seeded = seed();
            transaction.setRollbackOnly();
            return seeded;
        });
        AuthorizationAcceptance acceptance = Authorization.accept(fixture.authorizationId(), fixture.paymentCustomer(),
                fixture.merchantId(), fixture.verification().paymentMethodId(), fixture.merchantAttemptId(), AMOUNT,
                fixture.verification(), AuthorizationDecision.authorized(NOW, VALIDITY), NOW);
        // When・Then
        Assertions.assertThatThrownBy(() -> customerRepository.findForUpdateByMerchantIdAndId(
                fixture.merchantId(), fixture.paymentCustomer().id())).isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> verificationRepository.findForUpdateByIdAndPaymentMethodId(
                fixture.verification().id(), fixture.verification().paymentMethodId())).isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> authorizationRepository.findForUpdateByMerchantIdAndId(
                fixture.merchantId(), fixture.authorizationId())).isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> verificationRepository.save(acceptance.consumedVerification()))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> authorizationRepository.save(acceptance.authorization()))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> operationRepository.save(operation(fixture, PspOperationType.AUTHORIZE,
                fixture.authorizationId().value(), NOW))).isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId())).isEmpty();
    }

    @Test
    @DisplayName("顧客集約をロックして他の有効・無効手段を含む完全な状態に復元する")
    void rehydratesAllPaymentMethods() {
        // Given
        PaymentMethodId otherActive = new PaymentMethodId(newUuidV7());
        PaymentMethodId otherInactive = new PaymentMethodId(newUuidV7());
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                for (PaymentMethodId methodId : List.of(otherActive, otherInactive)) {
                    PaymentMethod method = PaymentMethod.register(methodId, fixture.paymentCustomer().id(),
                            MockInstrumentCode.MOCK_MASTERCARD, NOW);
                    jdbcTemplate.update("""
                            INSERT INTO mock_psp.payment_methods
                                (id, customer_id, mock_instrument_code, state, brand, last_four, created_at)
                            VALUES (:paymentMethodId, :customerId, :instrument, :state, :brand, :lastFour, :createdAt)
                            """, Map.of("paymentMethodId", method.id().value(), "customerId", method.paymentCustomerId().value(),
                            "instrument", method.mockInstrumentCode().name(), "state", methodId.equals(otherInactive) ? "INACTIVE" : "ACTIVE",
                            "brand", method.brand(), "lastFour", method.lastFour(), "createdAt", OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC)));
                }
                PaymentCustomer restored = customerRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.paymentCustomer().id()).orElseThrow();
                Assertions.assertThat(restored.paymentMethods()).hasSize(3);
                Assertions.assertThat(restored.lookupPaymentMethod(otherActive).state().name()).isEqualTo("ACTIVE");
                Assertions.assertThat(restored.lookupPaymentMethod(otherInactive).state().name()).isEqualTo("INACTIVE");
                Assertions.assertThatThrownBy(() -> restored.requireActivePaymentMethod(fixture.merchantId(), otherInactive))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThat(customerRepository.findForUpdateByMerchantIdAndId("other-merchant",
                        fixture.paymentCustomer().id())).isEmpty();
                Fixture otherCustomer = seed(MockInstrumentCode.MOCK_VISA, fixture.merchantId());
                PaymentCustomer other = customerRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        otherCustomer.paymentCustomer().id()).orElseThrow();
                Assertions.assertThatThrownBy(() -> other.requireActivePaymentMethod(fixture.merchantId(),
                        fixture.verification().paymentMethodId())).isInstanceOf(IllegalArgumentException.class);
                saveAcceptance(accept(fixture, NOW), operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                Assertions.assertThat(customerRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.paymentCustomer().id()).orElseThrow().paymentMethods())
                        .containsExactlyInAnyOrderElementsOf(restored.paymentMethods());
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("Repositoryは既存与信の版飛越と受付時不変値の偽造更新を拒否する")
    void rejectsForgedRepositoryReplacement() {
        // Given
        Instant effectiveAt = NOW.plusSeconds(1);
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance acceptance = accept(fixture, effectiveAt);
                saveAcceptance(acceptance, operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                Authorization current = acceptance.authorization().resolve(effectiveAt);
                authorizationRepository.save(current);
                Authorization skipped = copyWith(current, current.merchantAttemptId(), current.amount(), current.version() + 3);
                Authorization twoWithoutOperation = copyWith(current, current.merchantAttemptId(), current.amount(), current.version() + 2);
                Authorization forgedAmount = copyWith(current, current.merchantAttemptId(), new Money(2000, Money.Currency.JPY),
                        current.version() + 1);
                Authorization forgedAttempt = copyWith(current, new MerchantAttemptId(UUID.randomUUID()), current.amount(),
                        current.version() + 1);
                for (Authorization replacement : List.of(current, skipped, twoWithoutOperation, forgedAmount, forgedAttempt)) {
                    Assertions.assertThatThrownBy(() -> authorizationRepository.save(replacement))
                            .isInstanceOf(IllegalStateException.class);
                    Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId()))
                            .contains(current);
                }
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("未確定与信の解決とcapture受付を一度に行う正当な2版更新を保存する")
    void persistsResolveAndCaptureInOneUpdate() {
        // Given
        Instant effectiveAt = NOW.plusSeconds(1);
        CaptureId captureId = new CaptureId(newUuidV7());
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance acceptance = accept(fixture, effectiveAt);
                saveAcceptance(acceptance, operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                Authorization pending = acceptance.authorization();
                Authorization captured = pending.beginCapture(captureId, AMOUNT, succeededAt(effectiveAt), effectiveAt);
                Assertions.assertThat(captured.version()).isEqualTo(2);
                authorizationRepository.save(captured);
                operationRepository.save(operation(fixture, PspOperationType.CAPTURE, captureId.value(), effectiveAt));
                Assertions.assertThat(authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId()))
                        .contains(captured);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    private static Authorization copyWith(Authorization current, MerchantAttemptId merchantAttemptId, Money amount, long version) {
        return new Authorization(current.id(), current.paymentMethodId(), current.merchantId(), merchantAttemptId, amount,
                current.state(), current.decision(), current.expiresAt(), version, current.authorizationVoid(), current.capture());
    }

    private OffsetDateTime verificationUsedAt(Fixture fixture) {
        return jdbcTemplate.queryForObject("""
                SELECT used_at FROM mock_psp.mock_verifications WHERE id = :verificationId
                """, Map.of("verificationId", fixture.verification().id().value()), OffsetDateTime.class);
    }

    private Authorization runCaptureVoidRace(Fixture fixture, CaptureId captureId) throws Exception {
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contenderStarted = new CountDownLatch(1);
        AtomicInteger winnerPid = new AtomicInteger();
        AtomicInteger contenderPid = new AtomicInteger();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winner = executor.submit(() -> transactions.executeWithoutResult(transaction -> {
                winnerPid.set(currentPid());
                Authorization current = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Authorization pending = current.beginCapture(captureId, AMOUNT, succeededAt(NOW.plusSeconds(30)), NOW);
                authorizationRepository.save(pending);
                operationRepository.save(operation(fixture, PspOperationType.CAPTURE, captureId.value(), NOW));
                claimed.countDown();
                await(allowCommit);
            }));
            try {
                await(claimed);
                Future<?> contender = executor.submit(() -> {
                    authenticateVoid(fixture.merchantId());
                    try {
                        Assertions.assertThatThrownBy(() -> transactions.executeWithoutResult(transaction -> {
                            contenderPid.set(currentPid());
                            contenderStarted.countDown();
                            context.getBean(AuthorizationApplicationService.class).voidAuthorization(fixture.authorizationId(),
                                    new IdempotencyKey("fixture-key-123456"));
                        })).isInstanceOf(IllegalStateException.class);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                await(contenderStarted);
                awaitBlockedTransaction(winnerPid.get(), contenderPid.get());
                allowCommit.countDown();
                winner.get(15, TimeUnit.SECONDS);
                contender.get(15, TimeUnit.SECONDS);
                return authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), fixture.authorizationId()).orElseThrow();
            } finally {
                allowCommit.countDown();
            }
        } finally {
            removeFixture(fixture);
        }
    }

    private record PendingRoundTrip(
        Authorization accepted,
        Authorization restored,
        PspOperation replay,
        PspOperation originalOperation,
        Instant usedAt,
        boolean foreignAuthorizationAbsent
    ) {}

    private record VerificationLookup(
        MockVerification expected,
        MockVerification expectedOther,
        MockVerification unused,
        MockVerification other,
        MockVerification consumed,
        MockVerification used,
        boolean foreignAbsent,
        boolean reverseAbsent,
        boolean missing
    ) {}

    private record CustomerLookup(
        PaymentCustomer byId,
        PaymentCustomer byReference,
        PaymentCustomer empty,
        boolean foreignMissing,
        boolean foreignReferenceMissing,
        PaymentMethodId firstId,
        PaymentMethodId secondId
    ) {}

    private record CaptureLookup(
        Authorization pending,
        Authorization observed,
        Authorization saved,
        boolean missing,
        boolean foreign,
        int corrupted,
        Throwable invalidEvidence
    ) {}

    private record CaptureRoundTrip(
        Authorization restored,
        Authorization saved,
        Throwable staleUpdate
    ) {}

    private record VoidRoundTrip(
        Authorization saved,
        Throwable missingEvidence,
        Throwable foreignReplay
    ) {}

    private Fixture seed() {
        return seed(MockInstrumentCode.MOCK_VISA);
    }

    private Fixture seed(MockInstrumentCode instrumentCode) {
        return seed(instrumentCode, "demo-merchant-" + UUID.randomUUID());
    }

    private Fixture seed(MockInstrumentCode instrumentCode, String merchantId) {
        PaymentCustomerId paymentCustomerId = new PaymentCustomerId(newUuidV7());
        PaymentMethodId paymentMethodId = new PaymentMethodId(newUuidV7());
        MerchantCustomerReference merchantReference = new MerchantCustomerReference(UUID.randomUUID());
        PaymentMethod paymentMethod = PaymentMethod.register(paymentMethodId, paymentCustomerId, instrumentCode, NOW);
        PaymentCustomer paymentCustomer = new PaymentCustomer(paymentCustomerId, merchantId, merchantReference, List.of(paymentMethod));
        MockVerification verification = MockVerification.issue(new VerificationId(newUuidV7()),
                new OperationDigest(UUID.randomUUID().toString().replace("-", "").repeat(2)), "fixture-key",
                paymentMethodId, NOW);
        int customers = jdbcTemplate.update("""
                INSERT INTO mock_psp.payment_customers (id, merchant_id, merchant_reference)
                VALUES (:paymentCustomerId, :merchantId, :merchantReference)
                """, Map.of("paymentCustomerId", paymentCustomerId.value(), "merchantId", merchantId,
                        "merchantReference", merchantReference.value()));
        Assertions.assertThat(customers).isEqualTo(1);
        int methods = jdbcTemplate.update("""
                INSERT INTO mock_psp.payment_methods
                    (id, customer_id, mock_instrument_code, state, brand, last_four, created_at)
                VALUES (:paymentMethodId, :paymentCustomerId, :instrumentCode, 'ACTIVE', :brand, :lastFour, :createdAt)
                """, Map.of("paymentMethodId", paymentMethodId.value(), "paymentCustomerId", paymentCustomerId.value(),
                        "instrumentCode", instrumentCode.name(), "brand", paymentMethod.brand(), "lastFour", paymentMethod.lastFour(),
                        "createdAt", OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC)));
        Assertions.assertThat(methods).isEqualTo(1);
        int verifications = jdbcTemplate.update("""
                INSERT INTO mock_psp.mock_verifications (id, token_digest, key_version, method_id, expires_at)
                VALUES (:verificationId, :tokenDigest, :keyVersion, :paymentMethodId, :expiresAt)
                """, Map.of("verificationId", verification.id().value(), "tokenDigest", verification.tokenDigest().value(),
                        "keyVersion", verification.keyVersion(), "paymentMethodId", paymentMethodId.value(),
                        "expiresAt", OffsetDateTime.ofInstant(verification.expiresAt(), ZoneOffset.UTC)));
        Assertions.assertThat(verifications).isEqualTo(1);
        return new Fixture(paymentCustomer, verification, new AuthorizationId(newUuidV7()),
                new MerchantAttemptId(UUID.randomUUID()));
    }

    private AuthorizationAcceptance accept(Fixture fixture, Instant effectiveAt) {
        return accept(fixture, AuthorizationDecision.authorized(effectiveAt, VALIDITY));
    }

    private AuthorizationAcceptance accept(Fixture fixture, AuthorizationDecision decision) {
        PaymentCustomer customer = customerRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                fixture.paymentCustomer().id()).orElseThrow();
        MockVerification verification = verificationRepository.findForUpdateByIdAndPaymentMethodId(
                fixture.verification().id(), fixture.verification().paymentMethodId()).orElseThrow();
        return Authorization.accept(fixture.authorizationId(), customer, fixture.merchantId(),
                fixture.verification().paymentMethodId(), fixture.merchantAttemptId(), AMOUNT,
                verification, decision, NOW);
    }

    private void saveAcceptance(AuthorizationAcceptance acceptance, PspOperation operation) {
        verificationRepository.save(acceptance.consumedVerification());
        authorizationRepository.save(acceptance.authorization());
        operationRepository.save(operation);
    }

    private Authorization insertAuthorized(Fixture fixture) {
        AuthorizationAcceptance acceptance = accept(fixture, NOW);
        saveAcceptance(acceptance,
                operation(fixture, PspOperationType.AUTHORIZE, fixture.authorizationId().value(), NOW));
        return acceptance.authorization();
    }

    private static PspOperation operation(Fixture fixture, PspOperationType type, UUID resultId, Instant createdAt) {
        return new PspOperation(fixture.merchantId(), type, digest("a"), digest("b"), resultId, createdAt);
    }

    private static OperationDigest digest(String digit) {
        return new OperationDigest(digit.repeat(64));
    }

    private static OperationDecision succeededAt(Instant effectiveAt) {
        return new OperationDecision(OperationOutcome.SUCCEEDED, effectiveAt, null);
    }

    private static UUID newUuidV7() {
        return UUID.fromString("0195f8ab-1234-7000-8000-" + UUID.randomUUID().toString().substring(24));
    }

    private static void await(CountDownLatch latch) {
        try {
            Assertions.assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test interrupted", exception);
        }
    }

    private int currentPid() {
        Integer pid = jdbcTemplate.getJdbcTemplate().queryForObject("SELECT pg_backend_pid()", Integer.class);
        if (pid == null || pid <= 0) {
            throw new IllegalStateException("Fixture backend PID missing");
        }
        return pid;
    }

    private void awaitBlockedTransaction(int winnerPid, int contenderPid) throws InterruptedException {
        Assertions.assertThat(winnerPid).isPositive();
        Assertions.assertThat(contenderPid).isPositive().isNotEqualTo(winnerPid);
        for (int attempt = 0; attempt < 100; attempt++) {
            Boolean blocked = jdbcTemplate.queryForObject("""
                    SELECT :winnerPid = ANY(pg_blocking_pids(:contenderPid))
                    """, Map.of("winnerPid", winnerPid, "contenderPid", contenderPid), Boolean.class);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        Assertions.fail("Contending PostgreSQL session did not wait on the lock");
    }

    private void removeFixture(Fixture fixture) {
        List<Integer> deleted = transactions.execute(transaction -> List.of(
                jdbcTemplate.update("DELETE FROM mock_psp.psp_operations WHERE merchant_id = :merchantId",
                        Map.of("merchantId", fixture.merchantId())),
                jdbcTemplate.update("DELETE FROM mock_psp.captures WHERE authorization_id = :authorizationId",
                        Map.of("authorizationId", fixture.authorizationId().value())),
                jdbcTemplate.update("DELETE FROM mock_psp.authorization_voids WHERE authorization_id = :authorizationId",
                        Map.of("authorizationId", fixture.authorizationId().value())),
                jdbcTemplate.update("DELETE FROM mock_psp.authorizations WHERE id = :authorizationId",
                        Map.of("authorizationId", fixture.authorizationId().value())),
                jdbcTemplate.update("DELETE FROM mock_psp.mock_verifications WHERE id = :verificationId",
                        Map.of("verificationId", fixture.verification().id().value())),
                jdbcTemplate.update("DELETE FROM mock_psp.payment_methods WHERE id = :paymentMethodId",
                        Map.of("paymentMethodId", fixture.verification().paymentMethodId().value())),
                jdbcTemplate.update("DELETE FROM mock_psp.payment_customers WHERE id = :paymentCustomerId",
                        Map.of("paymentCustomerId", fixture.paymentCustomer().id().value()))));
        Assertions.assertThat(deleted.get(0)).isBetween(1, 2);
        Assertions.assertThat(deleted.get(1)).isBetween(0, 1);
        Assertions.assertThat(deleted.get(2)).isBetween(0, 1);
        Assertions.assertThat(deleted.subList(3, 7)).containsExactly(1, 1, 1, 1);
    }

    private record Fixture(
        PaymentCustomer paymentCustomer,
        MockVerification verification,
        AuthorizationId authorizationId,
        MerchantAttemptId merchantAttemptId
    ) {
        String merchantId() {
            return paymentCustomer.merchantId();
        }
    }
}
