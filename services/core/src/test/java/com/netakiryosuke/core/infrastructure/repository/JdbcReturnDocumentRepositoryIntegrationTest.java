package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.support.CorePersistenceFixture;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.UnexpectedRollbackException;

@EnabledIfEnvironmentVariable(named = "CORE_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcReturnDocumentRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");

    @Test
    @DisplayName("複数明細と逆順の時刻・UUIDでも金融通番順に元原価と配賦を復元する")
    void preservesFinancialSequence() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = sale(fixture, true);
        SaleLine product = sale.lines().stream().filter(line -> line.lineType() == SaleLineType.PRODUCT)
                .findFirst().orElseThrow();
        SaleLine shipping = sale.lines().stream().filter(line -> line.lineType() == SaleLineType.SHIPPING)
                .findFirst().orElseThrow();
        ReturnLine first = ReturnLine.reverse(id(4), product, 1, 1,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnLine shippingRefund = ReturnLine.reverse(id(3), shipping, 1, 0, shipping.amounts(), 0, 0);
        ReturnDocument earlier = returned(sale, id(9), NOW.plusSeconds(90), List.of(first, shippingRefund));
        ReturnLine second = ReturnLine.reverse(id(5), product, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);
        ReturnDocument later = returned(sale, id(8), NOW.plusSeconds(60), List.of(second));
        ReturnLine third = ReturnLine.reverse(id(6), product, 1, 1,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);
        ReturnDocument last = returned(sale, id(7), NOW.plusSeconds(30), List.of(third));

        // When
        ReturnDocument saved = commit(fixture, earlier, 3);
        commit(fixture, later, 4);
        commit(fixture, last, 5);

        // Then
        Assertions.assertThat(saved.lines()).containsExactly(shippingRefund, first);
        Assertions.assertThat(fixture.returnRepository.findById(earlier.id())).contains(saved);
        Assertions.assertThat(fixture.returnRepository.findById(later.id())).contains(later);
        Assertions.assertThat(fixture.returnRepository.findById(last.id())).contains(last);
        Assertions.assertThat(later.returnLoss()).isEqualTo(600);
        Assertions.assertThat(fixture.repository.findById(sale.id())).contains(sale);
    }

    @Test
    @DisplayName("元売上ロックで並行する過剰返品を先行確定後に拒否する")
    void serializesConcurrentReturns() throws Exception {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = sale(fixture, false);
        SaleLine product = sale.lines().getFirst();
        ReturnDocument first = returned(sale, id(8), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(id(4), product, 3, 3, product.amounts(), 1, 4)));
        ReturnDocument second = returned(sale, id(9), NOW.plusSeconds(11), List.of(
                ReturnLine.reverse(id(5), product, 3, 0, product.amounts(), 1, 4)));
        CountDownLatch firstSaved = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);

        // When・Then
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ReturnDocument> firstResult = executor.submit(() -> fixture.transactionTemplate.execute(status -> {
                inbound(fixture, first, 3, "ReturnRefunded");
                ReturnDocument saved = fixture.returnRepository.save(first);
                firstSaved.countDown();
                await(releaseFirst);
                return saved;
            }));
            try {
                Assertions.assertThat(firstSaved.await(10, TimeUnit.SECONDS)).isTrue();
                Future<ReturnDocument> secondResult = executor.submit(() -> fixture.transactionTemplate.execute(status -> {
                    inbound(fixture, second, 4, "ReturnRefunded");
                    secondEntered.countDown();
                    return fixture.returnRepository.save(second);
                }));
                Assertions.assertThat(secondEntered.await(10, TimeUnit.SECONDS)).isTrue();
                Assertions.assertThatThrownBy(() -> secondResult.get(300, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                releaseFirst.countDown();
                Assertions.assertThat(firstResult.get(10, TimeUnit.SECONDS)).isEqualTo(first);
                Assertions.assertThatThrownBy(() -> secondResult.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(IllegalArgumentException.class);
            } finally {
                releaseFirst.countDown();
            }
        }
        Assertions.assertThat(fixture.returnRepository.findById(first.id())).contains(first);
        Assertions.assertThat(fixture.returnRepository.findById(second.id())).isEmpty();
        Assertions.assertThat(inboundCount(fixture, second)).isZero();
    }

    @Test
    @DisplayName("前の金融返品が未計上の場合は後続を成功扱いせずTXをロールバックする")
    void rejectsMissingPriorReturn() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = sale(fixture, false);
        SaleLine product = sale.lines().getFirst();
        ReturnDocument first = returned(sale, id(8), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(id(4), product, 1, 1, new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2)));
        ReturnDocument later = returned(sale, id(9), NOW.plusSeconds(20), List.of(
                ReturnLine.reverse(id(5), product, 1, 1, new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1)));

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, first, 3, "ReturnRefunded");
            inbound(fixture, later, 4, "ReturnRefunded");
            Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(later))
                    .isInstanceOf(IllegalStateException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(inboundCount(fixture, first)).isZero();
        Assertions.assertThat(inboundCount(fixture, later)).isZero();
        Assertions.assertThat(fixture.returnRepository.findById(later.id())).isEmpty();
    }

    @Test
    @DisplayName("受信イベント型の不一致と別DataSourceまたはTX外の更新を拒否する")
    void rejectsInvalidWriteBoundary() {
        // Given
        CorePersistenceFixture fixture = fixture();
        CorePersistenceFixture other = fixture();
        SaleDocument sale = sale(fixture, false);
        SaleLine product = sale.lines().getFirst();
        ReturnDocument document = returned(sale, id(8), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(id(4), product, 3, 3, product.amounts(), 1, 4)));

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(document))
                .isInstanceOf(IllegalTransactionStateException.class);
        other.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(document))
                        .isInstanceOf(IllegalTransactionStateException.class));
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, document, 3, "OrderCancelled");
            Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(document))
                    .isInstanceOf(IllegalStateException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(inboundCount(fixture, document)).isZero();
        Assertions.assertThat(fixture.returnRepository.findById(document.id())).isEmpty();
    }

    @Test
    @DisplayName("重複した返品と元出荷不一致を拒否して不変の元伝票を保持する")
    void rejectsDuplicateAndWrongShipment() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = sale(fixture, false);
        SaleLine product = sale.lines().getFirst();
        ReturnDocument document = returned(sale, id(8), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(id(4), product, 1, 1, new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2)));
        commit(fixture, document, 3);
        ReturnDocument wrong = new ReturnDocument(id(9), sale.id(), sale.orderId(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), PostingTime.recorded(NOW.plusSeconds(20), NOW.plusSeconds(20)),
                document.signedAmounts(), document.lines());

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(
                status -> fixture.returnRepository.save(document))).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> commit(fixture, wrong, 4)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(fixture.returnRepository.findById(document.id())).contains(document);
        Assertions.assertThat(fixture.returnRepository.findById(wrong.id())).isEmpty();
        Assertions.assertThat(inboundCount(fixture, wrong)).isZero();
        Assertions.assertThat(fixture.repository.findById(sale.id())).contains(sale);
    }

    @Test
    @DisplayName("別売上の明細ID衝突によるDBエラーを捕捉しても取込・赤伝をロールバックする")
    void rollsBackOnLineInsertFailure() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument firstSale = sale(fixture, false);
        SaleDocument otherSale = sale(fixture, false);
        SaleLine firstProduct = firstSale.lines().getFirst();
        SaleLine otherProduct = otherSale.lines().getFirst();
        UUID duplicateId = id(4);
        ReturnDocument first = returned(firstSale, id(8), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(duplicateId, firstProduct, 3, 3, firstProduct.amounts(), 1, 4)));
        ReturnDocument other = returned(otherSale, id(9), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(duplicateId, otherProduct, 3, 3, otherProduct.amounts(), 1, 4)));
        commit(fixture, first, 3);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, other, 3, "ReturnRefunded");
            Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(other))
                    .isInstanceOf(DataAccessException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.returnRepository.findById(first.id())).contains(first);
        Assertions.assertThat(fixture.returnRepository.findById(other.id())).isEmpty();
        Assertions.assertThat(inboundCount(fixture, other)).isZero();
    }

    @Test
    @DisplayName("元売上に紐づく既存赤伝の受信型・注文・通番改ざんを累積から除外しない")
    void rejectsCorruptStoredReturnScope() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = sale(fixture, false);
        SaleDocument otherSale = sale(fixture, false);
        SaleLine product = sale.lines().getFirst();
        ReturnDocument first = returned(sale, id(8), NOW.plusSeconds(10), List.of(
                ReturnLine.reverse(id(4), product, 1, 1, new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2)));
        ReturnDocument next = returned(sale, id(9), NOW.plusSeconds(20), List.of(
                ReturnLine.reverse(id(5), product, 1, 1, new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1)));
        commit(fixture, first, 3);

        // When・Then
        assertTamperRejected(fixture, first, next, () -> fixture.jdbcClient.sql("""
                UPDATE core.inbound_events SET event_type = 'OrderCancelled' WHERE event_id = :eventId
                """).param("eventId", first.eventId()).update());
        assertTamperRejected(fixture, first, next, () -> fixture.jdbcClient.sql("""
                UPDATE core.inbound_events SET order_id = :orderId WHERE event_id = :eventId
                """).param("orderId", otherSale.orderId()).param("eventId", first.eventId()).update());
        assertTamperRejected(fixture, first, next, () -> fixture.jdbcClient.sql("""
                UPDATE core.inbound_events SET order_sequence = 4 WHERE event_id = :eventId
                """).param("eventId", sale.eventId()).update());
    }

    private static void assertTamperRejected(CorePersistenceFixture fixture, ReturnDocument first,
            ReturnDocument next, Runnable tamper) {
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            tamper.run();
            inbound(fixture, next, 5, "ReturnRefunded");
            Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(next))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Stored return event does not match original sale");
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.returnRepository.findById(first.id())).contains(first);
        Assertions.assertThat(fixture.returnRepository.findById(next.id())).isEmpty();
        Assertions.assertThat(inboundCount(fixture, next)).isZero();
    }

    private static CorePersistenceFixture fixture() {
        return new CorePersistenceFixture(System.getenv("CORE_JDBC_TEST_MARKER"));
    }

    private static SaleDocument sale(CorePersistenceFixture fixture, boolean withShipping) {
        SaleLine product = new SaleLine(id(1), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 3,
                new LedgerAmounts(3300, 1, 2999, 300, 3299), 1, 4, 1000,
                new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleLine shipping = new SaleLine(id(2), UUID.randomUUID(), SaleLineType.SHIPPING, null, 1,
                new LedgerAmounts(100, 0, 100, 0, 100), 0, 0, 0, null);
        List<SaleLine> lines = withShipping ? List.of(product, shipping) : List.of(product);
        LedgerAmounts amounts = withShipping ? product.amounts().plus(shipping.amounts()) : product.amounts();
        SaleDocument sale = SaleDocument.post(id(0), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, lines);
        return fixture.transactionTemplate.execute(status -> {
            fixture.jdbcClient.sql("""
                    INSERT INTO core.order_event_progresses (order_id, last_sequence, state, updated_at)
                    VALUES (:orderId, 2, 'SHIPPED', :time)
                    """).param("orderId", sale.orderId()).param("time", NOW.atOffset(ZoneOffset.UTC)).update();
            fixture.jdbcClient.sql("""
                    INSERT INTO core.inbound_events
                        (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                    VALUES (:acceptedId, :orderId, 1, :acceptedKey, :hash, 'OrderAccepted', :time),
                           (:eventId, :orderId, 2, :key, :hash, 'OrderShipped', :time)
                    """).param("acceptedId", UUID.randomUUID()).param("acceptedKey", UUID.randomUUID().toString())
                    .param("eventId", sale.eventId()).param("orderId", sale.orderId()).param("key", UUID.randomUUID().toString())
                    .param("hash", new byte[32]).param("time", NOW.atOffset(ZoneOffset.UTC)).update();
            return fixture.repository.save(sale);
        });
    }

    private static ReturnDocument returned(SaleDocument sale, UUID id, Instant time, List<ReturnLine> lines) {
        LedgerAmounts amounts = lines.stream().map(ReturnLine::signedAmounts).reduce(LedgerAmounts.zero(), LedgerAmounts::plus);
        return new ReturnDocument(id, sale.id(), sale.orderId(), sale.sourceShipmentId(), UUID.randomUUID(),
                UUID.randomUUID(), PostingTime.recorded(time, time), amounts, lines);
    }

    private static ReturnDocument commit(CorePersistenceFixture fixture, ReturnDocument document, long sequence) {
        return fixture.transactionTemplate.execute(status -> {
            inbound(fixture, document, sequence, "ReturnRefunded");
            return fixture.returnRepository.save(document);
        });
    }

    private static void inbound(CorePersistenceFixture fixture, ReturnDocument document, long sequence, String type) {
        fixture.jdbcClient.sql("""
                INSERT INTO core.inbound_events
                    (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                VALUES (:eventId, :orderId, :sequence, :key, :hash, :type, :time)
                """).param("eventId", document.eventId()).param("orderId", document.orderId())
                .param("sequence", sequence).param("key", UUID.randomUUID().toString())
                .param("hash", new byte[32]).param("type", type).param("time", NOW.atOffset(ZoneOffset.UTC)).update();
    }

    private static long inboundCount(CorePersistenceFixture fixture, ReturnDocument document) {
        return fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", document.eventId()).query(Long.class).single();
    }

    private static UUID id(int order) {
        return new UUID(0x0195f8ab12347000L + order, UUID.randomUUID().getLeastSignificantBits());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Fixture latch timeout");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fixture interrupted", exception);
        }
    }
}
