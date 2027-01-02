package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.PaymentAttempt;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptOperation;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptState;
import com.netakiryosuke.ec.domain.valueobject.PointReservationDecision;
import com.netakiryosuke.ec.test.support.GuardedCartFixtureDataSource;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "EC_CART_JDBC_TEST_ISOLATED", matches = "true")
class JdbcPaymentAttemptRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final GuardedCartFixtureDataSource dataSource = GuardedCartFixtureDataSource.create(
            System.getenv("EC_CART_JDBC_TEST_URL"), System.getenv("EC_CART_JDBC_TEST_USER"),
            System.getenv("EC_CART_JDBC_TEST_PASSWORD"), System.getenv("EC_CART_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcPaymentAttemptRepository repository = new JdbcPaymentAttemptRepository(jdbcClient);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("同一試行の固定操作キーと遅延成功補償を往復し旧処理権・古い版の更新を拒否する")
    void persistsRecoveryAndFencesStaleVersion() {
        // Given
        PaymentAttempt first = newAttempt(UUID.randomUUID(), UUID.randomUUID(),
                UUID.fromString("018f0000-0000-7000-8000-000000000001"),
                UUID.fromString("018f0000-0000-7000-8000-000000000002"));
        UUID oldLease = UUID.randomUUID();
        UUID newLease = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID authorizationId = UUID.randomUUID();
        // When
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedCheckout(first);
            Assertions.assertThat(repository.save(first)).isEqualTo(first);
            Assertions.assertThat(repository.findByIdForUpdate(first.id())).contains(first);
            PaymentAttempt leased = repository.save(first.acquireLease(oldLease, NOW, NOW.plusSeconds(10), 0));
            PaymentAttempt reserved = repository.save(leased.recordPointReservation(reservationId, oldLease, NOW, 1));
            PaymentAttempt unknown = repository.save(reserved.markUnknown(oldLease, NOW, 2));
            PaymentAttempt recovered = repository.save(unknown.acquireLease(newLease, NOW.plusSeconds(10),
                    NOW.plusSeconds(20), 3));
            Assertions.assertThatThrownBy(() -> repository.save(unknown.recordAuthorization(authorizationId,
                    oldLease, NOW.plusSeconds(9), 3))).isInstanceOf(OptimisticLockingFailureException.class);
            PaymentAttempt compensating = repository.save(recovered.decideNonAcceptance(newLease, NOW.plusSeconds(10), 4));
            PaymentAttempt lateSuccess = repository.save(compensating.recordAuthorization(authorizationId,
                    newLease, NOW.plusSeconds(11), 5));
            PaymentAttempt voided = repository.save(lateSuccess.completeVoid(newLease, NOW.plusSeconds(12), 6));

            Assertions.assertThat(repository.findById(first.id())).contains(voided);
            Assertions.assertThat(voided.state()).isEqualTo(PaymentAttemptState.VOIDED);
            Assertions.assertThat(voided.pointReservationDecision()).isEqualTo(PointReservationDecision.NON_ACCEPTANCE_DECIDED);
            Assertions.assertThat(voided.externalOperationKeys()).isEqualTo(first.externalOperationKeys());
            Assertions.assertThat(voided.pspAuthorizationId()).isEqualTo(authorizationId);
            Assertions.assertThat(voided.pointReservationId()).isEqualTo(reservationId);
            Assertions.assertThat(voided.orderId()).isNull();
            Assertions.assertThat(jdbcClient.sql("SELECT COUNT(*) FROM ec.ec_orders WHERE checkout_id = :checkoutId")
                    .param("checkoutId", first.checkoutId()).query(Long.class).single()).isZero();
            Assertions.assertThat(jdbcClient.sql("SELECT state FROM ec.checkouts WHERE id = :checkoutId")
                    .param("checkoutId", first.checkoutId()).query(String.class).single()).isEqualTo("PROCESSING");
        });
        // Then
        Assertions.assertThat(repository.findById(first.id())).isEmpty();
    }

    @Test
    @DisplayName("同一Checkoutの並行稼働試行は部分UNIQUEで拒否される")
    void rejectsSecondActiveAttempt() {
        // Given
        UUID checkoutId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        PaymentAttempt first = newAttempt(checkoutId, quoteId,
                UUID.fromString("018f0000-0000-7000-8000-000000000003"),
                UUID.fromString("018f0000-0000-7000-8000-000000000004"));
        PaymentAttempt second = newAttempt(checkoutId, quoteId,
                UUID.fromString("018f0000-0000-7000-8000-000000000005"),
                UUID.fromString("018f0000-0000-7000-8000-000000000006"));
        // When
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedCheckout(first);
            repository.save(first);
            Assertions.assertThatThrownBy(() -> repository.save(second))
                    .isInstanceOf(DataIntegrityViolationException.class);
        });
        // Then
        Assertions.assertThat(repository.findById(first.id())).isEmpty();
        Assertions.assertThat(repository.findById(second.id())).isEmpty();
    }

    @Test
    @DisplayName("見積版・固定金額・操作キーを書き換えず、壊れたJSONB操作キーは復元拒否する")
    void rejectsChangedSnapshotAndInvalidJson() {
        // Given
        PaymentAttempt first = newAttempt(UUID.randomUUID(), UUID.randomUUID(),
                UUID.fromString("018f0000-0000-7000-8000-000000000007"),
                UUID.fromString("018f0000-0000-7000-8000-000000000008"));
        UUID leaseId = UUID.randomUUID();
        // When
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedCheckout(first);
            repository.save(first);
            PaymentAttempt changed = new PaymentAttempt(first.id(), first.checkoutId(), first.orderCandidateId(),
                    first.state(), first.quoteId(), first.quoteVersion(), first.chargeYen() + 1, first.points(),
                    first.paymentMethodId(), null, null, first.pointReservationDecision(), first.externalOperationKeys(),
                    leaseId, NOW.plusSeconds(10), 1, first.createdAt());
            Assertions.assertThatThrownBy(() -> repository.save(changed)).isInstanceOf(IllegalStateException.class);
            Assertions.assertThat(repository.findById(first.id())).contains(first);
            jdbcClient.sql("""
                    UPDATE ec.payment_attempts
                    SET external_operation_keys = jsonb_set(external_operation_keys, '{AUTHORIZE}', '123'::jsonb)
                    WHERE id = :id
                    """).param("id", first.id()).update();
            Assertions.assertThatThrownBy(() -> repository.findById(first.id())).isInstanceOf(IllegalStateException.class);
        });
        // Then
        Assertions.assertThat(repository.findById(first.id())).isEmpty();
    }

    @Test
    @DisplayName("更新トランザクション外では保存と行ロックを拒否する")
    void requiresWriteTransaction() {
        // Given
        PaymentAttempt attempt = newAttempt(UUID.randomUUID(), UUID.randomUUID(),
                UUID.fromString("018f0000-0000-7000-8000-000000000009"),
                UUID.fromString("018f0000-0000-7000-8000-000000000010"));
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.save(attempt));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.findByIdForUpdate(attempt.id()));
    }

    private PaymentAttempt newAttempt(UUID checkoutId, UUID quoteId, UUID attemptId, UUID candidateId) {
        Map<PaymentAttemptOperation, String> keys = new EnumMap<>(PaymentAttemptOperation.class);
        for (PaymentAttemptOperation operation : PaymentAttemptOperation.values()) {
            keys.put(operation, "試行-quoted-\"-" + operation.name());
        }
        return PaymentAttempt.start(attemptId, checkoutId, candidateId, quoteId, 1, 900, 100,
                UUID.randomUUID(), keys, NOW);
    }

    private void seedCheckout(PaymentAttempt attempt) {
        UUID cartId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                VALUES (:cartId, :memberId, 0, :now, :now, 'CLAIMED')
                """)
                .param("cartId", cartId)
                .param("memberId", memberId)
                .param("now", NOW.atOffset(ZoneOffset.UTC))
                .update();
        jdbcClient.sql("""
                INSERT INTO ec.checkouts (id, cart_id, member_id, cart_version, state, inventory_reservation_id,
                    expires_at, requested_points, quote_id, quote_version, gross_yen, tax_yen, net_yen,
                    discount_yen, shipping_yen, charge_yen, created_at, version)
                VALUES (:checkoutId, :cartId, :memberId, 0, 'PROCESSING', :inventoryReservationId,
                    :expiresAt, 100, :quoteId, 1, 1000, 90, 810, 100, 0, 900, :now, 0)
                """)
                .param("checkoutId", attempt.checkoutId())
                .param("cartId", cartId)
                .param("memberId", memberId)
                .param("inventoryReservationId", UUID.randomUUID())
                .param("expiresAt", NOW.plusSeconds(60).atOffset(ZoneOffset.UTC))
                .param("quoteId", attempt.quoteId())
                .param("now", NOW.atOffset(ZoneOffset.UTC))
                .update();
    }
}
