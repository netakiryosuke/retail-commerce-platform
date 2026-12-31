package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.application.service.AuthorizationPersistenceApplicationService;
import com.netakiryosuke.mockpsp.test.support.GuardedPspFixtureDataSource;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "MOCK_PSP_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcAuthorizationRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Duration VALIDITY = Duration.ofSeconds(60);
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);
    private NamedParameterJdbcTemplate jdbcTemplate;
    private JdbcAuthorizationRepository authorizationRepository;
    private JdbcPspOperationRepository operationRepository;
    private TransactionTemplate transactions;
    private AuthorizationPersistenceApplicationService persistenceApplicationService;
    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        Assertions.assertThat(System.getenv("MOCK_PSP_JDBC_TEST_ISOLATED")).isEqualTo("true");
        GuardedPspFixtureDataSource dataSource = GuardedPspFixtureDataSource.create(
                System.getenv("MOCK_PSP_JDBC_TEST_URL"),
                System.getenv("MOCK_PSP_JDBC_TEST_USER"),
                System.getenv("MOCK_PSP_JDBC_TEST_PASSWORD"),
                System.getenv("MOCK_PSP_JDBC_TEST_MARKER"));
        jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> dataSource);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
        context.register(TransactionConfiguration.class, JdbcAuthorizationRepository.class, JdbcPspOperationRepository.class,
                JdbcPaymentCustomerRepository.class, JdbcMockVerificationRepository.class, AuthorizationPersistenceApplicationService.class);
        context.refresh();
        operationRepository = context.getBean(JdbcPspOperationRepository.class);
        authorizationRepository = context.getBean(JdbcAuthorizationRepository.class);
        persistenceApplicationService = context.getBean(AuthorizationPersistenceApplicationService.class);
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
    static class TransactionConfiguration {}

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
                persistenceApplicationService.insert(acceptance, authorizationOperation);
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
    @DisplayName("使用済み確認の再消費と異なる商店による受付を永続境界で拒否する")
    void rejectsSecondConsumptionAndForeignMerchant() {
        // Given
        String otherMerchant = "other-merchant";
        // When
        RejectedAcceptances result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance accepted = accept(fixture, NOW);
                persistenceApplicationService.insert(accepted, operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                AuthorizationAcceptance second = Authorization.accept(new AuthorizationId(newUuidV7()),
                        fixture.paymentCustomer(), fixture.merchantId(), fixture.verification().paymentMethodId(),
                        new MerchantAttemptId(UUID.randomUUID()), AMOUNT, fixture.verification(),
                        AuthorizationDecision.authorized(NOW, VALIDITY), NOW);
                AuthorizationAcceptance foreign = new AuthorizationAcceptance(new Authorization(
                        new AuthorizationId(newUuidV7()), second.authorization().paymentMethodId(), otherMerchant,
                        second.authorization().merchantAttemptId(), AMOUNT, AuthorizationState.AUTHORIZED,
                        second.authorization().decision(), second.authorization().expiresAt(), 0, null, null),
                        second.consumedVerification(), NOW);
                Throwable reuse = Assertions.catchThrowable(() -> persistenceApplicationService.insert(second,
                        operation(fixture, PspOperationType.AUTHORIZE, second.authorization().id().value(), NOW)));
                Throwable wrongMerchant = Assertions.catchThrowable(() -> persistenceApplicationService.insert(foreign,
                        new PspOperation(otherMerchant, PspOperationType.AUTHORIZE, digest("c"), digest("d"),
                                foreign.authorization().id().value(), NOW)));
                return new RejectedAcceptances(reuse, wrongMerchant,
                        authorizationRepository.findByMerchantIdAndId(fixture.merchantId(), second.authorization().id()).isEmpty());
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.reuse()).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(result.wrongMerchant()).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(result.secondAuthorizationAbsent()).isTrue();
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
                persistenceApplicationService.update(pending, initial.version(), claimedAt, operation(fixture,
                        PspOperationType.CAPTURE, captureId.value(), claimedAt));
                Authorization restored = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Authorization completed = restored.resolve(completedAt);
                persistenceApplicationService.update(completed, restored.version(), completedAt);
                Authorization saved = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Throwable staleUpdate = Assertions.catchThrowable(
                        () -> persistenceApplicationService.update(pending, initial.version(), claimedAt));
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
    @DisplayName("期限前にEXPIREDへ置換したり版を飛ばした状態を保存できない")
    void rejectsArbitraryReplacement() {
        // Given
        Instant expiry = NOW.plus(VALIDITY);
        // When
        List<Throwable> failures = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                Authorization initial = insertAuthorized(fixture);
                Authorization earlyExpiry = new Authorization(initial.id(), initial.paymentMethodId(), initial.merchantId(),
                        initial.merchantAttemptId(), initial.amount(), AuthorizationState.EXPIRED, initial.decision(),
                        expiry, initial.version() + 1, null, null);
                Authorization skippedVersion = new Authorization(initial.id(), initial.paymentMethodId(), initial.merchantId(),
                        initial.merchantAttemptId(), initial.amount(), AuthorizationState.EXPIRED, initial.decision(),
                        expiry, initial.version() + 2, null, null);
                Throwable premature = Assertions.catchThrowable(() -> persistenceApplicationService.update(
                        earlyExpiry, initial.version(), NOW));
                Throwable skipped = Assertions.catchThrowable(() -> persistenceApplicationService.update(
                        skippedVersion, initial.version(), expiry));
                return List.of(premature, skipped);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(failures).allSatisfy(failure -> Assertions.assertThat(failure)
                .isInstanceOf(IllegalStateException.class));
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
                persistenceApplicationService.update(pending, initial.version(), NOW, voidOperation);
                Authorization restored = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                Authorization completed = restored.resolve(completion);
                persistenceApplicationService.update(completed, restored.version(), completion);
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
    @DisplayName("永続化された拒否fixtureを成功与信に偽装できず正しい拒否結果のみ受付できる")
    void rejectsForgedSuccessForDeclineFixture() {
        // Given
        AuthorizationDecision success = AuthorizationDecision.authorized(NOW, VALIDITY);
        AuthorizationDecision declined = new AuthorizationDecision(AuthorizationOutcome.DECLINED, NOW, null, FailureCode.DECLINED);
        // When
        DeclineFixtureResult result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed(MockInstrumentCode.MOCK_DECLINE);
                Authorization forgedAuthorization = new Authorization(fixture.authorizationId(),
                        fixture.verification().paymentMethodId(), fixture.merchantId(), fixture.merchantAttemptId(),
                        AMOUNT, AuthorizationState.AUTHORIZED, success, success.plannedExpiresAt(), 0, null, null);
                AuthorizationAcceptance forged = new AuthorizationAcceptance(forgedAuthorization,
                        fixture.verification().consume(fixture.verification().paymentMethodId(), NOW), NOW);
                PspOperation operation = operation(fixture, PspOperationType.AUTHORIZE, forgedAuthorization.id().value(), NOW);
                Throwable rejected = Assertions.catchThrowable(() -> persistenceApplicationService.insert(forged, operation));
                boolean beforeAbsent = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).isEmpty();
                OffsetDateTime consumedBefore = verificationUsedAt(fixture);
                boolean replayBeforeAbsent = operationRepository.findByMerchantIdAndOperationAndKeyHash(
                        fixture.merchantId(), PspOperationType.AUTHORIZE, operation.keyHash()).isEmpty();

                AuthorizationAcceptance valid = Authorization.accept(fixture.authorizationId(), fixture.paymentCustomer(),
                        fixture.merchantId(), fixture.verification().paymentMethodId(), fixture.merchantAttemptId(),
                        AMOUNT, fixture.verification(), declined, NOW);
                persistenceApplicationService.insert(valid, operation);
                Authorization saved = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                return new DeclineFixtureResult(rejected, beforeAbsent, consumedBefore, replayBeforeAbsent, saved, valid.authorization());
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.rejected()).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(result.beforeAbsent()).isTrue();
        Assertions.assertThat(result.consumedBefore()).isNull();
        Assertions.assertThat(result.replayBeforeAbsent()).isTrue();
        Assertions.assertThat(result.saved()).isEqualTo(result.expected());
        Assertions.assertThat(result.saved().state()).isEqualTo(AuthorizationState.DECLINED);
    }

    @Test
    @DisplayName("確認証跡・操作結果参照・新規IDが正本と一致しない受付は副作用なく拒否する")
    void rejectsInvalidInitialAcceptanceEvidence() {
        // Given
        AuthorizationId existingStyleId = new AuthorizationId(UUID.randomUUID());
        // When
        InvalidInitialResult result = transactions.execute(transaction -> {
            try {
                Fixture fixture = seed();
                AuthorizationAcceptance accepted = accept(fixture, NOW);
                Authorization authorization = accepted.authorization();
                PspOperation operation = operation(fixture, PspOperationType.AUTHORIZE, authorization.id().value(), NOW);
                MockVerification consumed = accepted.consumedVerification();
                MockVerification fakeVerification = new MockVerification(consumed.id(), digest("c"),
                        consumed.keyVersion(), consumed.paymentMethodId(), consumed.expiresAt(), consumed.usedAt());
                AuthorizationAcceptance forged = new AuthorizationAcceptance(authorization, fakeVerification, NOW);
                Throwable invalidVerification = Assertions.catchThrowable(() -> persistenceApplicationService.insert(forged, operation));
                Throwable invalidOperation = Assertions.catchThrowable(() -> persistenceApplicationService.insert(accepted,
                        operation(fixture, PspOperationType.AUTHORIZE, newUuidV7(), NOW)));
                Authorization oldIdAuthorization = new Authorization(existingStyleId, authorization.paymentMethodId(),
                        authorization.merchantId(), authorization.merchantAttemptId(), authorization.amount(),
                        authorization.state(), authorization.decision(), authorization.expiresAt(), 0, null, null);
                Throwable invalidNewId = Assertions.catchThrowable(() -> persistenceApplicationService.insert(
                        new AuthorizationAcceptance(oldIdAuthorization, consumed, NOW),
                        operation(fixture, PspOperationType.AUTHORIZE, existingStyleId.value(), NOW)));
                OffsetDateTime consumedBefore = verificationUsedAt(fixture);
                boolean beforeAbsent = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).isEmpty();
                boolean replayBeforeAbsent = operationRepository.findByMerchantIdAndOperationAndKeyHash(
                        fixture.merchantId(), PspOperationType.AUTHORIZE, operation.keyHash()).isEmpty();
                persistenceApplicationService.insert(accepted, operation);
                Authorization saved = authorizationRepository.findByMerchantIdAndId(fixture.merchantId(),
                        fixture.authorizationId()).orElseThrow();
                return new InvalidInitialResult(List.of(invalidVerification, invalidOperation, invalidNewId), consumedBefore,
                        beforeAbsent, replayBeforeAbsent, saved, authorization);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        // Then
        Assertions.assertThat(result.failures()).allSatisfy(failure -> Assertions.assertThat(failure)
                .isInstanceOf(IllegalArgumentException.class));
        Assertions.assertThat(result.consumedBefore()).isNull();
        Assertions.assertThat(result.beforeAbsent()).isTrue();
        Assertions.assertThat(result.replayBeforeAbsent()).isTrue();
        Assertions.assertThat(result.saved()).isEqualTo(result.expected());
    }

    @Test
    @DisplayName("ApplicationService自身のTXで後段の操作履歴失敗時に確認消費と与信をロールバックする")
    void rollsBackAcceptanceWhenOperationInsertFails() {
        // Given
        Fixture fixture = transactions.execute(transaction -> seed());
        // When・Then
        try {
            AuthorizationAcceptance acceptance = accept(fixture, NOW);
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
            Assertions.assertThatThrownBy(() -> persistenceApplicationService.insert(acceptance, invalidOperation))
                    .isInstanceOf(DataAccessException.class);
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
    @DisplayName("別DataSourceのTXではRepositoryのロックと書込みを開始しない")
    void rejectsTransactionOnDifferentDataSource() {
        // Given
        DataSource different = Mockito.mock(DataSource.class);
        JdbcAuthorizationRepository differentRepository = new JdbcAuthorizationRepository(different);
        // When・Then
        transactions.executeWithoutResult(transaction -> {
            Assertions.assertThatThrownBy(() -> differentRepository.findForUpdateByMerchantIdAndId(
                    "fixture-merchant", new AuthorizationId(newUuidV7())))
                    .isInstanceOf(IllegalStateException.class);
            transaction.setRollbackOnly();
        });
        Mockito.verifyNoInteractions(different);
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
                JdbcPaymentCustomerRepository customerRepository = context.getBean(JdbcPaymentCustomerRepository.class);
                PaymentCustomer restored = customerRepository.findActiveForUpdateByMerchantIdAndPaymentMethodId(fixture.merchantId(),
                        fixture.verification().paymentMethodId()).orElseThrow();
                Assertions.assertThat(restored.paymentMethods()).hasSize(3);
                Assertions.assertThat(restored.lookupPaymentMethod(otherActive).state().name()).isEqualTo("ACTIVE");
                Assertions.assertThat(restored.lookupPaymentMethod(otherInactive).state().name()).isEqualTo("INACTIVE");
                Assertions.assertThat(customerRepository.findActiveForUpdateByMerchantIdAndPaymentMethodId(fixture.merchantId(), otherInactive)).isEmpty();
                Assertions.assertThat(customerRepository.findActiveForUpdateByMerchantIdAndPaymentMethodId("other-merchant", otherActive)).isEmpty();
                persistenceApplicationService.insert(accept(fixture, NOW), operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                Assertions.assertThat(customerRepository.findActiveForUpdateByMerchantIdAndPaymentMethodId(fixture.merchantId(), otherActive)
                        .orElseThrow().paymentMethods()).containsExactlyInAnyOrderElementsOf(restored.paymentMethods());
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
                persistenceApplicationService.insert(acceptance, operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                Authorization current = acceptance.authorization().resolve(effectiveAt);
                persistenceApplicationService.update(current, acceptance.authorization().version(), effectiveAt);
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
                persistenceApplicationService.insert(acceptance, operation(fixture, PspOperationType.AUTHORIZE,
                        fixture.authorizationId().value(), NOW));
                Authorization pending = acceptance.authorization();
                Authorization captured = pending.beginCapture(captureId, AMOUNT, succeededAt(effectiveAt), effectiveAt);
                Assertions.assertThat(captured.version()).isEqualTo(2);
                persistenceApplicationService.update(captured, pending.version(), effectiveAt,
                        operation(fixture, PspOperationType.CAPTURE, captureId.value(), effectiveAt));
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

    private record DeclineFixtureResult(
        Throwable rejected,
        boolean beforeAbsent,
        OffsetDateTime consumedBefore,
        boolean replayBeforeAbsent,
        Authorization saved,
        Authorization expected
    ) {}

    private record InvalidInitialResult(
        List<Throwable> failures,
        OffsetDateTime consumedBefore,
        boolean beforeAbsent,
        boolean replayBeforeAbsent,
        Authorization saved,
        Authorization expected
    ) {}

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
                persistenceApplicationService.update(pending, current.version(), NOW,
                        operation(fixture, PspOperationType.CAPTURE, captureId.value(), NOW));
                claimed.countDown();
                await(allowCommit);
            }));
            try {
                await(claimed);
                Future<?> contender = executor.submit(() -> transactions.executeWithoutResult(transaction -> {
                    contenderPid.set(currentPid());
                    contenderStarted.countDown();
                    Authorization current = authorizationRepository.findForUpdateByMerchantIdAndId(fixture.merchantId(),
                            fixture.authorizationId()).orElseThrow();
                    Assertions.assertThatThrownBy(() -> current.beginVoid(succeededAt(NOW.plusSeconds(1)),
                            NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
                    transaction.setRollbackOnly();
                }));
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

    private record RejectedAcceptances(
        Throwable reuse,
        Throwable wrongMerchant,
        boolean secondAuthorizationAbsent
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
        String merchantId = "demo-merchant-" + UUID.randomUUID();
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

    private static AuthorizationAcceptance accept(Fixture fixture, Instant effectiveAt) {
        return Authorization.accept(fixture.authorizationId(), fixture.paymentCustomer(), fixture.merchantId(),
                fixture.verification().paymentMethodId(), fixture.merchantAttemptId(), AMOUNT,
                fixture.verification(), AuthorizationDecision.authorized(effectiveAt, VALIDITY), NOW);
    }

    private Authorization insertAuthorized(Fixture fixture) {
        AuthorizationAcceptance acceptance = accept(fixture, NOW);
        persistenceApplicationService.insert(acceptance,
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
