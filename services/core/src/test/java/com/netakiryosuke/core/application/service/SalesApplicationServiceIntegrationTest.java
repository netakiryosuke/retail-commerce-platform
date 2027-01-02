package com.netakiryosuke.core.application.service;

import com.netakiryosuke.core.application.port.CostLookupPort;
import com.netakiryosuke.core.application.port.SalesIdGenerator;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.event.ShipmentEvent;
import com.netakiryosuke.core.domain.event.ShipmentEventLine;
import com.netakiryosuke.core.domain.repository.OrderEventProgressRepository;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.EffectiveCost;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.infrastructure.dao.InboundEventDao;
import com.netakiryosuke.core.infrastructure.dao.OrderEventProgressDao;
import com.netakiryosuke.core.infrastructure.repository.JdbcInboundEventRepository;
import com.netakiryosuke.core.infrastructure.repository.JdbcOrderEventProgressRepository;
import com.netakiryosuke.core.support.CorePersistenceFixture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@EnabledIfEnvironmentVariable(named = "CORE_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class SalesApplicationServiceIntegrationTest {
    private static final Instant OCCURRED = Instant.parse("2027-01-01T15:00:00Z");
    private static final Instant NOW = OCCURRED.plusSeconds(5);
    private final CorePersistenceFixture fixture = new CorePersistenceFixture(System.getenv("CORE_JDBC_TEST_MARKER"));
    private final ShipmentEvent event = shipment(UUID.randomUUID());
    private final CostSnapshot cost = new CostSnapshot(UUID.randomUUID(), 3, 500);
    private final AtomicInteger lookupCount = new AtomicInteger();

    @Test
    @DisplayName("原価取得はTX外、台帳と受信記録と進捗は同時確定し、再送は原価照会不要")
    void postsAndReplays() {
        // Given
        accepted();
        SalesApplicationService service = service(costPort(), progress());
        // When
        service.postShipment(event);
        service.postShipment(event);
        // Then
        SaleDocument document = fixture.repository.findByOrderIdAndSourceShipmentId(event.orderId(), event.shipmentId())
                .orElseThrow();
        Assertions.assertThat(document.postingTime().businessDate().toString()).isEqualTo("2027-01-02");
        Assertions.assertThat(document.costAmount()).isEqualTo(500);
        Assertions.assertThat(document.lines()).hasSize(1);
        Assertions.assertThat(document.lines().getFirst().cost()).isEqualTo(cost);
        Assertions.assertThat(document.lines().getFirst().sourceLineId()).isEqualTo(event.lines().getFirst().lineId());
        Assertions.assertThat(lookupCount.get()).isEqualTo(1);
        Assertions.assertThat(sequence()).isEqualTo(2);
        Assertions.assertThat(inboundCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("成立の欠番および同一業務キー別イベントは成功記録を作成しない")
    void rejectsSequenceAndEvidenceConflict() {
        // Given
        SalesApplicationService service = service(costPort(), progress());
        // When・Then
        Assertions.assertThatThrownBy(() -> service.postShipment(event)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(lookupCount.get()).isZero();
        Assertions.assertThat(inboundCount()).isZero();
        accepted();
        service.postShipment(event);
        ShipmentEvent conflict = new ShipmentEvent(UUID.randomUUID(), event.orderId(), event.memberId(),
                event.orderSequence(), event.occurredAt(), event.businessKey(), event.correlationId(), event.payloadHash(),
                event.shipmentId(), event.pointReservationId(), event.amounts(), event.earnedPoints(),
                event.earnRuleVersion(), event.lines());
        Assertions.assertThatThrownBy(() -> service.postShipment(conflict)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(lookupCount.get()).isEqualTo(1);
        Assertions.assertThat(sequence()).isEqualTo(2);
        Assertions.assertThat(inboundCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("原価欠損・版期間不正・途中の進捗永続化失敗では全て未計上")
    void rollsBackPosting() {
        // Given
        accepted();
        SalesApplicationService missing = service((ids, at) -> List.of(), progress());
        // When・Then
        Assertions.assertThatThrownBy(() -> missing.postShipment(event)).isInstanceOf(IllegalStateException.class);
        assertUnposted();
        SalesApplicationService expired = service((ids, at) ->
                List.of(new EffectiveCost(ids.getFirst(), cost, at.minusSeconds(5), at)), progress());
        Assertions.assertThatThrownBy(() -> expired.postShipment(event)).isInstanceOf(IllegalStateException.class);
        assertUnposted();
        OrderEventProgressRepository delegate = progress();
        OrderEventProgressRepository failing = org.mockito.Mockito.mock(OrderEventProgressRepository.class);
        org.mockito.Mockito.when(failing.findByIdForUpdate(event.orderId()))
                .thenAnswer(invocation -> delegate.findByIdForUpdate(event.orderId()));
        org.mockito.Mockito.doThrow(new IllegalStateException("Synthetic failure"))
                .when(failing).update(org.mockito.ArgumentMatchers.any());
        Assertions.assertThatThrownBy(() -> service(costPort(), failing).postShipment(event))
                .isInstanceOf(IllegalStateException.class);
        assertUnposted();
    }

    @Test
    @DisplayName("外側TXを持つ呼出元を拒否し原価をTX内で呼ばない")
    void rejectsAmbientTransaction() {
        // Given
        accepted();
        SalesApplicationService service = service(costPort(), progress());
        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(
                status -> service.postShipment(event))).isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThat(lookupCount.get()).isZero();
        assertUnposted();
    }

    private SalesApplicationService service(CostLookupPort port, OrderEventProgressRepository progress) {
        SalesIdGenerator generator = at -> new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
        SalesApplicationService target = new SalesApplicationService(
                new JdbcInboundEventRepository(new InboundEventDao(fixture.jdbcClient)), progress, fixture.repository,
                Optional.of(port), Optional.of(generator), fixture.transactionTemplate, Clock.fixed(NOW, ZoneOffset.UTC));
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(fixture.transactionTemplate.getTransactionManager(),
                new AnnotationTransactionAttributeSource()));
        return (SalesApplicationService) proxy.getProxy();
    }

    private OrderEventProgressRepository progress() {
        return new JdbcOrderEventProgressRepository(new OrderEventProgressDao(fixture.jdbcClient));
    }

    private CostLookupPort costPort() {
        return (ids, at) -> {
            Assertions.assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            Assertions.assertThat(at).isEqualTo(OCCURRED);
            Assertions.assertThat(ids).containsExactly(event.lines().getFirst().product().skuId());
            lookupCount.incrementAndGet();
            return List.of(new EffectiveCost(ids.getFirst(), cost, at.minusSeconds(10), null));
        };
    }

    private ShipmentEvent shipment(UUID orderId) {
        ProductSnapshot product = new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "商品", "分類");
        LedgerAmounts amounts = new LedgerAmounts(1100, 0, 1000, 100, 1100);
        ShipmentEventLine line = new ShipmentEventLine(UUID.randomUUID(), SaleLineType.PRODUCT, product,
                1, amounts, 0, 10, 1000);
        return new ShipmentEvent(UUID.randomUUID(), orderId, UUID.randomUUID(), 2, OCCURRED,
                new BusinessKey("shipped:" + orderId), "correlation", new PayloadHash(new byte[32]), UUID.randomUUID(),
                null, amounts, 10, "v1", List.of(line));
    }

    private void accepted() {
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    INSERT INTO core.order_event_progresses (order_id, last_sequence, state, updated_at)
                    VALUES (:id, 1, 'ACCEPTED', :at)
                    """).param("id", event.orderId()).param("at", OCCURRED.minusSeconds(1).atOffset(ZoneOffset.UTC)).update();
            fixture.jdbcClient.sql("""
                    INSERT INTO core.inbound_events
                        (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                    VALUES (:eventId, :id, 1, :key, :hash, 'OrderAccepted', :at)
                    """).param("eventId", UUID.randomUUID()).param("id", event.orderId())
                    .param("key", "accepted:" + event.orderId()).param("hash", new byte[32])
                    .param("at", OCCURRED.minusSeconds(1).atOffset(ZoneOffset.UTC)).update();
        });
    }

    private long sequence() {
        return fixture.jdbcClient.sql("""
                SELECT last_sequence FROM core.order_event_progresses WHERE order_id = :id
                """).param("id", event.orderId()).query(Long.class).single();
    }

    private long inboundCount() {
        return fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", event.eventId()).query(Long.class).single();
    }

    private void assertUnposted() {
        Assertions.assertThat(sequence()).isEqualTo(1);
        Assertions.assertThat(inboundCount()).isZero();
        Assertions.assertThat(fixture.repository.findByOrderIdAndSourceShipmentId(event.orderId(), event.shipmentId())).isEmpty();
    }
}
