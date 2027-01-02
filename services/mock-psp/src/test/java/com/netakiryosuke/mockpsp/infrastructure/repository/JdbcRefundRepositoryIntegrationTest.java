package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.repository.RefundRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import com.netakiryosuke.mockpsp.infrastructure.dao.RefundDao;
import com.netakiryosuke.mockpsp.test.support.GuardedPspFixtureDataSource;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "MOCK_PSP_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcRefundRepositoryIntegrationTest {
    private static final String MERCHANT = "refund-fixture-merchant";
    private static final String OTHER_MERCHANT = "refund-fixture-other";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Money AMOUNT = new Money(500, Money.Currency.JPY);
    private JdbcClient jdbcClient;
    private RefundRepository refundRepository;
    private DataSourceTransactionManager transactionManager;
    private TransactionStatus transaction;

    @BeforeEach
    void setUp() {
        Assertions.assertThat(System.getenv("MOCK_PSP_JDBC_TEST_ISOLATED")).isEqualTo("true");
        GuardedPspFixtureDataSource dataSource = GuardedPspFixtureDataSource.create(
                System.getenv("MOCK_PSP_JDBC_TEST_URL"),
                System.getenv("MOCK_PSP_JDBC_TEST_USER"),
                System.getenv("MOCK_PSP_JDBC_TEST_PASSWORD"),
                System.getenv("MOCK_PSP_JDBC_TEST_MARKER"));
        jdbcClient = JdbcClient.create(dataSource);
        refundRepository = new JdbcRefundRepository(new RefundDao(jdbcClient));
        transactionManager = new DataSourceTransactionManager(dataSource);
        DefaultTransactionDefinition definition = new DefaultTransactionDefinition();
        definition.setTimeout(20);
        transaction = transactionManager.getTransaction(definition);
    }

    @AfterEach
    void rollbackFixture() {
        if (transaction != null) {
            transactionManager.rollback(transaction);
        }
    }

    @Test
    @DisplayName("商店と参照IDで確定前後の返金を保存された状態のまま正確に復元する")
    void restoresMerchantScopedStoredRefunds() {
        // Given
        CaptureId captureId = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId otherCaptureId = seedCapture(OTHER_MERCHANT, OperationState.SUCCEEDED, true);
        MerchantRefundReference reference = new MerchantRefundReference(UUID.randomUUID());
        Refund pending = seedRefund(captureId, MERCHANT, reference, AMOUNT,
                OperationState.PENDING, new OperationDecision(OperationOutcome.FAILED, NOW.plusSeconds(1),
                        FailureCode.OPERATION_FAILED));
        Refund other = seedRefund(otherCaptureId, OTHER_MERCHANT, reference, AMOUNT,
                OperationState.SUCCEEDED, new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null));
        Refund failed = seedRefund(captureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()), AMOUNT,
                OperationState.FAILED, new OperationDecision(OperationOutcome.FAILED, NOW, FailureCode.OPERATION_FAILED));
        CaptureId lateCapture = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        jdbcClient.sql("""
                UPDATE mock_psp.captures SET effective_at = :effectiveAt WHERE id = :id
                """)
                .param("effectiveAt", NOW.plusSeconds(51).atOffset(ZoneOffset.UTC))
                .param("id", lateCapture.value())
                .update();
        Refund late = seedRefund(lateCapture, MERCHANT, new MerchantRefundReference(UUID.randomUUID()), AMOUNT,
                OperationState.SUCCEEDED, new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(60), null));
        // When
        Refund restored = refundRepository.findByMerchantIdAndId(MERCHANT, pending.id()).orElseThrow();
        // Then
        Assertions.assertThat(restored).isEqualTo(pending);
        Assertions.assertThat(restored.completedAt()).isNull();
        Assertions.assertThat(restored.failureCode()).isNull();
        Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(MERCHANT, reference))
                .contains(pending);
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, failed.id())).contains(failed);
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, late.id())).contains(late);
        Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(
                MERCHANT, late.merchantRefundReference())).contains(late);
        Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(OTHER_MERCHANT, reference))
                .contains(other);
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(OTHER_MERCHANT, pending.id())).isEmpty();
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, other.id())).isEmpty();
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, new RefundId(UUID.randomUUID()))).isEmpty();
    }

    @Test
    @DisplayName("元captureの商店・成功状態・金額と矛盾する返金を照会対象に含めない")
    void excludesInconsistentOriginalCaptures() {
        // Given
        CaptureId captureId = seedCapture(OTHER_MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId pendingCaptureId = seedCapture(MERCHANT, OperationState.PENDING, true);
        CaptureId succeededCaptureId = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        OperationDecision decision = new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null);
        Refund wrongMerchant = seedRefund(captureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()),
                AMOUNT, OperationState.PENDING, decision);
        Refund pendingCapture = seedRefund(pendingCaptureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()),
                AMOUNT, OperationState.PENDING, decision);
        Refund excessive = seedRefund(succeededCaptureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()),
                new Money(1001, Money.Currency.JPY), OperationState.PENDING, decision);
        // When・Then
        for (Refund refund : List.of(wrongMerchant, pendingCapture, excessive)) {
            Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, refund.id())).isEmpty();
            Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(
                    MERCHANT, refund.merchantRefundReference())).isEmpty();
        }
    }

    @Test
    @DisplayName("元capture確定時刻より早い返金の不正な履歴は直接照会でも取得しない")
    void excludesRefundBeforeCaptureEffectiveTime() {
        // Given
        CaptureId captureId = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        Refund invalid = seedRefund(captureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()), AMOUNT,
                OperationState.SUCCEEDED, new OperationDecision(OperationOutcome.SUCCEEDED, NOW.minusNanos(1000), null));
        Refund boundary = seedRefund(captureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()), AMOUNT,
                OperationState.SUCCEEDED, new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null));
        // When・Then
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, invalid.id())).isEmpty();
        Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(
                MERCHANT, invalid.merchantRefundReference())).isEmpty();
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, boundary.id())).contains(boundary);
        Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(
                MERCHANT, boundary.merchantRefundReference())).contains(boundary);
    }

    @Test
    @DisplayName("元captureに正規受付証跡がないか受付時刻と与信・結果が矛盾する返金を取得しない")
    void excludesInvalidCaptureAcceptanceEvidence() {
        // Given
        CaptureId missingEvidence = seedCapture(MERCHANT, OperationState.SUCCEEDED, false);
        CaptureId expiredAcceptance = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId amountMismatch = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId uncompletedAuthorization = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId beforeAuthorization = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId afterCapture = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);

        jdbcClient.sql("""
                UPDATE mock_psp.captures SET effective_at = :effectiveAt WHERE id = :id
                """)
                .param("effectiveAt", NOW.plusSeconds(51).atOffset(ZoneOffset.UTC))
                .param("id", expiredAcceptance.value())
                .update();
        jdbcClient.sql("""
                UPDATE mock_psp.psp_operations SET created_at = :createdAt
                WHERE merchant_id = :merchantId AND operation = 'CAPTURE' AND result_ref = :resultRef
                """)
                .param("createdAt", NOW.plusSeconds(50).atOffset(ZoneOffset.UTC))
                .param("merchantId", MERCHANT)
                .param("resultRef", expiredAcceptance.value().toString())
                .update();
        jdbcClient.sql("""
                UPDATE mock_psp.captures SET amount = 999 WHERE id = :id
                """)
                .param("id", amountMismatch.value())
                .update();
        jdbcClient.sql("""
                UPDATE mock_psp.authorizations SET state = 'AUTHORIZED'
                WHERE id = (SELECT authorization_id FROM mock_psp.captures WHERE id = :captureId)
                """)
                .param("captureId", uncompletedAuthorization.value())
                .update();
        jdbcClient.sql("""
                UPDATE mock_psp.psp_operations SET created_at = :createdAt
                WHERE merchant_id = :merchantId AND operation = 'CAPTURE' AND result_ref = :resultRef
                """)
                .param("createdAt", NOW.minusSeconds(11).atOffset(ZoneOffset.UTC))
                .param("merchantId", MERCHANT)
                .param("resultRef", beforeAuthorization.value().toString())
                .update();
        jdbcClient.sql("""
                UPDATE mock_psp.psp_operations SET created_at = :createdAt
                WHERE merchant_id = :merchantId AND operation = 'CAPTURE' AND result_ref = :resultRef
                """)
                .param("createdAt", NOW.plusSeconds(1).atOffset(ZoneOffset.UTC))
                .param("merchantId", MERCHANT)
                .param("resultRef", afterCapture.value().toString())
                .update();

        OperationDecision decision = new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(60), null);
        List<Refund> invalidRefunds = List.of(missingEvidence, expiredAcceptance, amountMismatch,
                uncompletedAuthorization, beforeAuthorization, afterCapture).stream()
                .map(captureId -> seedRefund(captureId, MERCHANT, new MerchantRefundReference(UUID.randomUUID()),
                        AMOUNT, OperationState.PENDING, decision))
                .toList();
        // When・Then
        for (Refund refund : invalidRefunds) {
            Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, refund.id())).isEmpty();
            Assertions.assertThat(refundRepository.findByMerchantIdAndMerchantRefundReference(
                    MERCHANT, refund.merchantRefundReference())).isEmpty();
        }
    }

    @Test
    @DisplayName("元captureを商店境界内でロックし部分返金を追記して復元する")
    void locksAndStoresRefunds() {
        // Given
        CaptureId captureId = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        CaptureId pending = seedCapture(MERCHANT, OperationState.PENDING, true);
        CaptureId withoutEvidence = seedCapture(MERCHANT, OperationState.SUCCEEDED, false);
        Refund refund = new Refund(new RefundId(UUID.randomUUID()), captureId, MERCHANT,
                new MerchantRefundReference(UUID.randomUUID()), AMOUNT, OperationState.PENDING,
                new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(1), null));
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(
                () -> refundRepository.findAllForUpdateByMerchantIdAndCaptureId(OTHER_MERCHANT, captureId));
        Assertions.assertThatIllegalStateException().isThrownBy(
                () -> refundRepository.findAllForUpdateByMerchantIdAndCaptureId(MERCHANT, pending));
        Assertions.assertThatIllegalStateException().isThrownBy(
                () -> refundRepository.findAllForUpdateByMerchantIdAndCaptureId(MERCHANT, withoutEvidence));
        Assertions.assertThat(refundRepository.findAllForUpdateByMerchantIdAndCaptureId(MERCHANT, captureId)).isEmpty();
        Assertions.assertThat(refundRepository.save(refund)).isEqualTo(refund);
        Assertions.assertThat(refundRepository.findAllForUpdateByMerchantIdAndCaptureId(MERCHANT, captureId)).containsExactly(refund);
        Assertions.assertThat(refundRepository.findByMerchantIdAndId(MERCHANT, refund.id())).contains(refund);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> refundRepository.save(refund));
        Assertions.assertThatIllegalStateException().isThrownBy(
                () -> refundRepository.findAllForUpdateByMerchantIdAndCaptureId(OTHER_MERCHANT, captureId));
    }

    @Test
    @DisplayName("履歴の不整合を無視して返金枠を過大評価しない")
    void rejectsForeignHistoryForLockedCapture() {
        // Given
        CaptureId captureId = seedCapture(MERCHANT, OperationState.SUCCEEDED, true);
        seedRefund(captureId, OTHER_MERCHANT, new MerchantRefundReference(UUID.randomUUID()), AMOUNT,
                OperationState.PENDING, new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(1), null));
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(
                () -> refundRepository.findAllForUpdateByMerchantIdAndCaptureId(MERCHANT, captureId));
    }

    @Test
    @DisplayName("同じcaptureの返金履歴取得は行ロックで待機し先行TXの確定後に新しい履歴を観測する")
    void serializesRefundHistoryOnOriginalCapture() throws Exception {
        // Given
        String merchantId = "refund-lock-" + UUID.randomUUID();
        CaptureId captureId = seedCapture(merchantId, OperationState.SUCCEEDED, true);
        Refund first = new Refund(new RefundId(UUID.randomUUID()), captureId, merchantId,
                new MerchantRefundReference(UUID.randomUUID()), new Money(700, Money.Currency.JPY),
                OperationState.SUCCEEDED, new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null));
        transactionManager.commit(transaction);
        transaction = null;
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        transactions.setTimeout(20);
        CountDownLatch saved = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicInteger firstPid = new AtomicInteger();
        AtomicInteger secondPid = new AtomicInteger();
        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> firstWrite = executor.submit(() -> transactions.executeWithoutResult(status -> {
                firstPid.set(jdbcClient.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                Assertions.assertThat(refundRepository.findAllForUpdateByMerchantIdAndCaptureId(merchantId, captureId))
                        .isEmpty();
                refundRepository.save(first);
                saved.countDown();
                await(finish);
            }));
            try {
                await(saved);
                Future<List<Refund>> secondRead = executor.submit(() -> transactions.execute(status -> {
                    secondPid.set(jdbcClient.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                    waiting.countDown();
                    return refundRepository.findAllForUpdateByMerchantIdAndCaptureId(merchantId, captureId);
                }));
                await(waiting);
                Assertions.assertThat(secondPid.get()).isNotEqualTo(firstPid.get());
                boolean blocked = false;
                for (int i = 0; i < 100; i++) {
                    blocked = jdbcClient.sql("SELECT :firstPid = ANY(pg_blocking_pids(:secondPid))")
                            .param("firstPid", firstPid.get())
                            .param("secondPid", secondPid.get())
                            .query(Boolean.class).single();
                    if (blocked) {
                        break;
                    }
                    TimeUnit.MILLISECONDS.sleep(50);
                }
                Assertions.assertThat(blocked).isTrue();
                finish.countDown();
                firstWrite.get(15, TimeUnit.SECONDS);
                Assertions.assertThat(secondRead.get(15, TimeUnit.SECONDS)).containsExactly(first);
            } finally {
                finish.countDown();
            }
        } finally {
            transactions.executeWithoutResult(status -> {
                jdbcClient.sql("DELETE FROM mock_psp.refunds WHERE capture_id = :captureId")
                        .param("captureId", captureId.value()).update();
                jdbcClient.sql("DELETE FROM mock_psp.psp_operations WHERE merchant_id = :merchantId")
                        .param("merchantId", merchantId).update();
                jdbcClient.sql("DELETE FROM mock_psp.captures WHERE id = :captureId")
                        .param("captureId", captureId.value()).update();
                jdbcClient.sql("DELETE FROM mock_psp.authorizations WHERE merchant_id = :merchantId")
                        .param("merchantId", merchantId).update();
                jdbcClient.sql("""
                        DELETE FROM mock_psp.payment_methods
                        WHERE customer_id IN (SELECT id FROM mock_psp.payment_customers WHERE merchant_id = :merchantId)
                        """)
                        .param("merchantId", merchantId).update();
                jdbcClient.sql("DELETE FROM mock_psp.payment_customers WHERE merchant_id = :merchantId")
                        .param("merchantId", merchantId).update();
            });
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            Assertions.assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test interrupted", exception);
        }
    }

    private CaptureId seedCapture(String merchantId, OperationState state, boolean includeCaptureOperation) {
        UUID customerId = UUID.randomUUID();
        UUID methodId = UUID.randomUUID();
        UUID authorizationId = UUID.randomUUID();
        CaptureId captureId = new CaptureId(UUID.randomUUID());
        jdbcClient.sql("""
                INSERT INTO mock_psp.payment_customers (id, merchant_id, merchant_reference)
                VALUES (:id, :merchantId, :reference)
                """)
                .param("id", customerId)
                .param("merchantId", merchantId)
                .param("reference", UUID.randomUUID())
                .update();
        jdbcClient.sql("""
                INSERT INTO mock_psp.payment_methods (id, customer_id, mock_instrument_code, state, brand, last_four, created_at)
                VALUES (:id, :customerId, 'MOCK_VISA', 'ACTIVE', 'MOCK VISA', '0001', :createdAt)
                """)
                .param("id", methodId)
                .param("customerId", customerId)
                .param("createdAt", NOW.atOffset(ZoneOffset.UTC))
                .update();
        jdbcClient.sql("""
                INSERT INTO mock_psp.authorizations
                (id, method_id, merchant_id, merchant_attempt_id, amount, currency, state, final_outcome,
                 effective_at, planned_expires_at, expires_at, failure_code, version)
                VALUES (:id, :methodId, :merchantId, :attemptId, 1000, 'JPY', :state, 'AUTHORIZED',
                        :effectiveAt, :expiresAt, :expiresAt, NULL, 1)
                """)
                .param("id", authorizationId)
                .param("methodId", methodId)
                .param("merchantId", merchantId)
                .param("attemptId", UUID.randomUUID())
                .param("state", state == OperationState.PENDING ? "CAPTURE_PENDING" : "CAPTURED")
                .param("effectiveAt", NOW.minusSeconds(10).atOffset(ZoneOffset.UTC))
                .param("expiresAt", NOW.plusSeconds(50).atOffset(ZoneOffset.UTC))
                .update();
        jdbcClient.sql("""
                INSERT INTO mock_psp.captures
                (id, authorization_id, amount, currency, state, final_outcome, effective_at, failure_code)
                VALUES (:id, :authorizationId, 1000, 'JPY', :state, 'SUCCEEDED', :effectiveAt, NULL)
                """)
                .param("id", captureId.value())
                .param("authorizationId", authorizationId)
                .param("state", state.name())
                .param("effectiveAt", (state == OperationState.PENDING ? NOW.plusSeconds(1) : NOW).atOffset(ZoneOffset.UTC))
                .update();
        if (includeCaptureOperation) {
            jdbcClient.sql("""
                    INSERT INTO mock_psp.psp_operations
                    (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
                    VALUES (:merchantId, 'CAPTURE', :keyHash, :inputHash, :resultRef, :createdAt)
                    """)
                    .param("merchantId", merchantId)
                    .param("keyHash", captureId.value().toString().replace("-", "").repeat(2))
                    .param("inputHash", authorizationId.toString().replace("-", "").repeat(2))
                    .param("resultRef", captureId.value().toString())
                    .param("createdAt", NOW.atOffset(ZoneOffset.UTC))
                    .update();
        }
        return captureId;
    }

    private Refund seedRefund(CaptureId captureId, String merchantId, MerchantRefundReference reference, Money amount,
            OperationState state, OperationDecision decision) {
        Refund refund = new Refund(new RefundId(UUID.randomUUID()), captureId, merchantId, reference, amount, state, decision);
        jdbcClient.sql("""
                INSERT INTO mock_psp.refunds
                (id, capture_id, merchant_id, merchant_refund_reference, amount, currency, state,
                 final_outcome, effective_at, failure_code)
                VALUES (:id, :captureId, :merchantId, :reference, :amount, :currency, :state,
                        :outcome, :effectiveAt, :failureCode)
                """)
                .param("id", refund.id().value())
                .param("captureId", captureId.value())
                .param("merchantId", merchantId)
                .param("reference", reference.value())
                .param("amount", amount.amount())
                .param("currency", amount.currency().name())
                .param("state", state.name())
                .param("outcome", decision.outcome().name())
                .param("effectiveAt", decision.effectiveAt().atOffset(ZoneOffset.UTC))
                .param("failureCode", decision.failureCode() == null ? null : decision.failureCode().name())
                .update();
        return refund;
    }
}
