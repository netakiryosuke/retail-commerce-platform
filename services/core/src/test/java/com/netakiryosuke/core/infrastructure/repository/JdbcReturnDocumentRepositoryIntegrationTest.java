package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.MarginAmounts;
import com.netakiryosuke.core.domain.valueobject.MarginSummary;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.valueobject.SalesGroup;
import com.netakiryosuke.core.domain.valueobject.SalesGrouping;
import com.netakiryosuke.core.domain.valueobject.SalesSummary;
import com.netakiryosuke.core.infrastructure.dao.SalesSummaryDao;
import com.netakiryosuke.core.infrastructure.dao.MarginSummaryDao;
import com.netakiryosuke.core.support.CorePersistenceFixture;
import com.netakiryosuke.core.support.CoreReturnFixture;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;

@EnabledIfEnvironmentVariable(named = "CORE_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcReturnDocumentRepositoryIntegrationTest {
    private static final OffsetDateTime NOW = CoreReturnFixture.NOW.atOffset(ZoneOffset.UTC);

    @Test
    @DisplayName("元売上の固定原価・元明細を参照して部分返品赤伝を保存し注文sequence順で復元する")
    void savesReturnsInSequence() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument first = CoreReturnFixture.first(sale);
        ReturnDocument second = CoreReturnFixture.second(sale, first);
        storeSale(fixture, sale);

        // When
        storeReturn(fixture, sale, first, 3);
        storeReturn(fixture, sale, second, 4);
        List<ReturnDocument> history = fixture.transactionTemplate.execute(status ->
                fixture.returnRepository.findBySaleDocumentIdForUpdate(sale.id()));

        // Then
        Assertions.assertThat(history).containsExactly(first, second);
        Assertions.assertThat(fixture.returnRepository.findById(first.id())).contains(first);
        Assertions.assertThat(fixture.returnRepository.findById(second.id())).contains(second);
        Assertions.assertThat(first.returnLoss()).isEqualTo(600);
        Assertions.assertThat(second.returnLoss()).isZero();
        Assertions.assertThat(fixture.repository.findById(sale.id())).contains(sale);
    }

    @Test
    @DisplayName("注文IDと元返品IDを両方照合し同一注文の複数赤伝を区別する")
    void findsReturnsByBusinessIdentifiers() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        SaleDocument anotherSale = CoreReturnFixture.sale();
        ReturnDocument first = CoreReturnFixture.first(sale);
        ReturnDocument second = CoreReturnFixture.second(sale, first);
        ReturnDocument anotherReturn = CoreReturnFixture.first(anotherSale);
        storeSale(fixture, sale);
        storeSale(fixture, anotherSale);
        storeReturn(fixture, sale, first, 3);
        storeReturn(fixture, sale, second, 4);
        storeReturn(fixture, anotherSale, anotherReturn, 3);

        // When・Then
        Assertions.assertThat(fixture.returnRepository.findByOrderIdAndSourceReturnId(
                sale.orderId(), first.sourceReturnId())).contains(first);
        Assertions.assertThat(fixture.returnRepository.findByOrderIdAndSourceReturnId(
                sale.orderId(), second.sourceReturnId())).contains(second);
        Assertions.assertThat(fixture.returnRepository.findByOrderIdAndSourceReturnId(
                anotherSale.orderId(), anotherReturn.sourceReturnId())).contains(anotherReturn);
        Assertions.assertThat(fixture.returnRepository.findByOrderIdAndSourceReturnId(
                anotherSale.orderId(), first.sourceReturnId())).isEmpty();
        Assertions.assertThat(fixture.returnRepository.findByOrderIdAndSourceReturnId(
                sale.orderId(), anotherReturn.sourceReturnId())).isEmpty();
        Assertions.assertThat(fixture.returnRepository.findByOrderIdAndSourceReturnId(
                sale.orderId(), UUID.randomUUID())).isEmpty();
    }

    @Test
    @DisplayName("別注文でも同一元返品IDの二重計上を拒否し後発の受信記録も残さない")
    void rejectsDuplicateSourceReturnAcrossOrders() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        SaleDocument anotherSale = CoreReturnFixture.sale();
        ReturnDocument first = CoreReturnFixture.first(sale);
        ReturnDocument anotherReturn = CoreReturnFixture.first(anotherSale);
        ReturnDocument duplicate = new ReturnDocument(
                anotherReturn.id(),
                anotherReturn.saleDocumentId(),
                anotherReturn.orderId(),
                anotherReturn.originalShipmentId(),
                first.sourceReturnId(),
                anotherReturn.eventId(),
                anotherReturn.postingTime(),
                anotherReturn.signedAmounts(),
                anotherReturn.lines());
        storeSale(fixture, sale);
        storeSale(fixture, anotherSale);
        storeReturn(fixture, sale, first, 3);

        // When・Then
        Assertions.assertThatThrownBy(() -> storeReturn(fixture, anotherSale, duplicate, 3))
                .isInstanceOf(DuplicateKeyException.class);
        Assertions.assertThat(fixture.returnRepository.findById(duplicate.id())).isEmpty();
        Assertions.assertThat(fixture.returnRepository.findById(first.id())).contains(first);
        Assertions.assertThat(fixture.repository.findById(anotherSale.id())).contains(anotherSale);
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", duplicate.eventId()).query(Long.class).single()).isZero();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.return_lines WHERE return_document_id = :id
                """).param("id", duplicate.id()).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("商品と送料の複数赤伝明細を欠落なく復元し送料原価・損失はゼロ")
    void restoresProductAndShippingLines() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument productSale = CoreReturnFixture.sale();
        SaleLine product = productSale.lines().getFirst();
        SaleLine shipping = new SaleLine(CoreReturnFixture.id(), UUID.randomUUID(), SaleLineType.SHIPPING,
                null, 1, new LedgerAmounts(100, 0, 100, 0, 100), 0, 0, 0, null);
        SaleDocument sale = SaleDocument.post(productSale.id(), productSale.orderId(), productSale.sourceShipmentId(),
                productSale.eventId(), productSale.postingTime(), product.amounts().plus(shipping.amounts()),
                List.of(product, shipping));
        ReturnLine productReturn = CoreReturnFixture.first(sale).lines().getFirst();
        ReturnLine shippingReturn = ReturnLine.reverse(CoreReturnFixture.id(), shipping, 1, 0, shipping.amounts(), 0, 0);
        ReturnDocument document = ReturnDocument.post(CoreReturnFixture.id(), sale.id(), sale.orderId(),
                sale.sourceShipmentId(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(CoreReturnFixture.NOW.plusSeconds(1), CoreReturnFixture.NOW.plusSeconds(2)),
                productReturn.signedAmounts().plus(shippingReturn.signedAmounts()), List.of(productReturn, shippingReturn),
                sale, List.of());
        storeSale(fixture, sale);

        // When
        storeReturn(fixture, sale, document, 3);
        ReturnDocument restored = fixture.returnRepository.findById(document.id()).orElseThrow();

        // Then
        Assertions.assertThat(restored.lines()).containsExactlyInAnyOrder(productReturn, shippingReturn);
        Assertions.assertThat(restored.signedAmounts()).isEqualTo(document.signedAmounts());
        Assertions.assertThat(restored.costAmount()).isEqualTo(-600);
        Assertions.assertThat(restored.returnLoss()).isEqualTo(600);
    }

    @Test
    @DisplayName("元出荷IDの不一致を拒否する")
    void rejectsWrongShipment() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument valid = CoreReturnFixture.first(sale);
        ReturnDocument mismatch = new ReturnDocument(valid.id(), valid.saleDocumentId(), valid.orderId(),
                UUID.randomUUID(), valid.sourceReturnId(), valid.eventId(), valid.postingTime(),
                valid.signedAmounts(), valid.lines());
        storeSale(fixture, sale);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            insertReturnInbound(fixture, mismatch, 3);
            fixture.returnRepository.save(mismatch);
        })).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.returnRepository.findById(mismatch.id())).isEmpty();
        Assertions.assertThat(fixture.repository.findById(sale.id())).contains(sale);
    }

    @Test
    @DisplayName("明細照合失敗の途中例外を捕捉しても受信・伝票をロールバックする")
    void rejectsMismatchedOriginalLine() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument valid = CoreReturnFixture.first(sale);
        ReturnLine original = valid.lines().getFirst();
        ReturnLine wrong = new ReturnLine(original.id(), original.saleLineId(), UUID.randomUUID(), original.lineType(),
                original.signedQuantity(), original.resellableQuantity(), original.signedAmounts(), original.signedCostAmount(),
                original.usedPointsReturned(), original.earnedPointsRevoked(), original.taxRateBasisPoints(), original.returnLoss());
        ReturnDocument mismatch = new ReturnDocument(valid.id(), valid.saleDocumentId(), valid.orderId(),
                valid.originalShipmentId(), valid.sourceReturnId(), valid.eventId(), valid.postingTime(),
                valid.signedAmounts(), List.of(wrong));
        storeSale(fixture, sale);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            insertReturnInbound(fixture, mismatch, 3);
            Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(mismatch))
                    .isInstanceOf(IllegalStateException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.returnRepository.findById(mismatch.id())).isEmpty();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", mismatch.eventId()).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("既済返品より小さい受信sequenceの赤伝を追記しない")
    void rejectsEarlierSequence() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument first = CoreReturnFixture.first(sale);
        ReturnDocument second = CoreReturnFixture.second(sale, first);
        storeSale(fixture, sale);
        storeReturn(fixture, sale, first, 4);

        // When・Then
        Assertions.assertThatThrownBy(() -> storeReturn(fixture, sale, second, 3))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.returnRepository.findById(second.id())).isEmpty();
        Assertions.assertThat(fixture.returnRepository.findById(first.id())).contains(first);
    }

    @Test
    @DisplayName("赤伝保存後の呼出側TX失敗で受信・伝票・明細をロールバックする")
    void rollsBackReturn() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument document = CoreReturnFixture.first(sale);
        storeSale(fixture, sale);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            insertReturnInbound(fixture, document, 3);
            fixture.returnRepository.save(document);
            throw new IllegalStateException("Synthetic rollback");
        })).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.returnRepository.findById(document.id())).isEmpty();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", document.eventId()).query(Long.class).single()).isZero();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.return_lines WHERE return_document_id = :id
                """).param("id", document.id()).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("元売上行ロック・保存はTX必須で同一受信情報がない赤伝を拒否する")
    void requiresTransactionAndInbound() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument document = CoreReturnFixture.first(sale);
        storeSale(fixture, sale);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.returnRepository.findBySaleDocumentIdForUpdate(sale.id()))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> fixture.returnRepository.save(document))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.returnRepository.save(document))).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.returnRepository.findById(document.id())).isEmpty();
    }

    @Test
    @DisplayName("READ COMMITTED以外で履歴をロック取得できない")
    void rejectsRepeatableRead() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        storeSale(fixture, sale);
        fixture.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status ->
                fixture.returnRepository.findBySaleDocumentIdForUpdate(sale.id())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("同じ元売上明細の別TXは先行TX終了まで待機し確定済み履歴を読む")
    void waitsForCommittedHistory() throws Exception {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument document = CoreReturnFixture.first(sale);
        storeSale(fixture, sale);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch waiting = new CountDownLatch(1);

        // When
        List<ReturnDocument> committed;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> writer = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
                fixture.returnRepository.findBySaleDocumentIdForUpdate(sale.id());
                insertReturnInbound(fixture, document, 3);
                fixture.returnRepository.save(document);
                locked.countDown();
                await(finish);
            }));
            try {
                await(locked);
                Future<List<ReturnDocument>> reader = executor.submit(() -> fixture.transactionTemplate.execute(status -> {
                    waiting.countDown();
                    return fixture.returnRepository.findBySaleDocumentIdForUpdate(sale.id());
                }));
                await(waiting);
                Assertions.assertThatThrownBy(() -> reader.get(300, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                finish.countDown();
                writer.get(10, TimeUnit.SECONDS);
                committed = reader.get(10, TimeUnit.SECONDS);
            } finally {
                finish.countDown();
            }
        }

        // Then
        Assertions.assertThat(committed).containsExactly(document);
    }

    @Test
    @DisplayName("月次通常売上と専用原価集計はJST業務日で赤伝を別月計上し商品・送料・返品損失を区別する")
    void summarizesSalesAndReturnsByBusinessMonth() {
        // Given
        CorePersistenceFixture fixture = fixture();
        JdbcSalesSummaryRepository summaries = new JdbcSalesSummaryRepository(new SalesSummaryDao(fixture.jdbcClient));
        JdbcMarginSummaryRepository margins = new JdbcMarginSummaryRepository(new MarginSummaryDao(fixture.jdbcClient));
        SaleDocument productSale = CoreReturnFixture.sale();
        SaleLine product = productSale.lines().getFirst();
        SaleLine shipping = new SaleLine(CoreReturnFixture.id(), UUID.randomUUID(), SaleLineType.SHIPPING,
                null, 1, new LedgerAmounts(110, 0, 100, 10, 110), 0, 0, 1000, null);
        Instant saleOccurredAt = Instant.parse("2031-12-31T14:59:59Z");
        Instant returnOccurredAt = Instant.parse("2031-12-31T15:00:00Z");
        Instant postedAt = Instant.parse("2032-02-01T00:00:00Z");
        SaleDocument sale = SaleDocument.post(productSale.id(), productSale.orderId(), productSale.sourceShipmentId(),
                productSale.eventId(), PostingTime.recorded(saleOccurredAt, postedAt),
                product.amounts().plus(shipping.amounts()), List.of(product, shipping));
        ReturnLine productReturn = ReturnLine.reverse(CoreReturnFixture.id(), product, 1, 0,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnLine shippingReturn = ReturnLine.reverse(CoreReturnFixture.id(), shipping, 1, 0, shipping.amounts(), 0, 0);
        ReturnDocument returned = ReturnDocument.post(CoreReturnFixture.id(), sale.id(), sale.orderId(),
                sale.sourceShipmentId(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(returnOccurredAt, postedAt),
                productReturn.signedAmounts().plus(shippingReturn.signedAmounts()),
                List.of(productReturn, shippingReturn), sale, List.of());
        LocalDate firstDay = LocalDate.of(2031, 12, 31);
        LocalDate secondDay = LocalDate.of(2032, 1, 1);
        SalesSummary december = new SalesSummary(new SalesGroup(SalesGrouping.MONTH, "2031-12", "2031年12月"),
                1999, 0, 100, 210, 2309, 1, 2, 0);
        SalesSummary january = new SalesSummary(new SalesGroup(SalesGrouping.MONTH, "2032-01", "2032年1月"),
                0, -999, -100, -110, -1209, -1, 0, -1);

        MarginSummary decemberMargin = new MarginSummary(december.group(), new MarginAmounts(1999, 1200, 0));
        MarginSummary januaryMargin = new MarginSummary(january.group(), new MarginAmounts(-999, -600, 600));

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            try {
                storeSale(fixture, sale);
                storeReturn(fixture, sale, returned, 3);
                Assertions.assertThat(margins.findMonthlySummariesByBusinessDateBetween(firstDay, secondDay))
                        .containsExactly(decemberMargin, januaryMargin);
                Assertions.assertThat(margins.findMonthlySummariesByBusinessDateBetween(firstDay, firstDay)).containsExactly(decemberMargin);
                Assertions.assertThat(margins.findMonthlySummariesByBusinessDateBetween(secondDay, secondDay)).containsExactly(januaryMargin);
                Assertions.assertThat(margins.findMonthlySummariesByBusinessDateBetween(firstDay.minusDays(1), firstDay.minusDays(1)))
                        .isEmpty();
                Assertions.assertThat(summaries.findMonthlySummariesByBusinessDateBetween(firstDay, secondDay))
                        .containsExactly(december, january);
                Assertions.assertThat(summaries.findMonthlySummariesByBusinessDateBetween(firstDay, firstDay)).containsExactly(december);
                Assertions.assertThat(summaries.findMonthlySummariesByBusinessDateBetween(secondDay, secondDay)).containsExactly(january);
                Assertions.assertThat(summaries.findMonthlySummariesByBusinessDateBetween(firstDay.minusDays(1), firstDay.minusDays(1)))
                        .isEmpty();
            } finally {
                status.setRollbackOnly();
            }
        });
        Assertions.assertThat(summaries.findMonthlySummariesByBusinessDateBetween(firstDay, secondDay)).isEmpty();
        Assertions.assertThat(margins.findMonthlySummariesByBusinessDateBetween(firstDay, secondDay)).isEmpty();
    }

    @Test
    @DisplayName("日次通常売上と専用原価集計は同月内のJST日付で赤伝を別日計上し遅延到来と送料を区別する")
    void summarizesSalesAndReturnsByBusinessDay() {
        // Given
        CorePersistenceFixture fixture = fixture();
        JdbcSalesSummaryRepository summaries = new JdbcSalesSummaryRepository(new SalesSummaryDao(fixture.jdbcClient));
        JdbcMarginSummaryRepository margins = new JdbcMarginSummaryRepository(new MarginSummaryDao(fixture.jdbcClient));
        SaleDocument productSale = CoreReturnFixture.sale();
        SaleLine product = productSale.lines().getFirst();
        SaleLine shipping = new SaleLine(CoreReturnFixture.id(), UUID.randomUUID(), SaleLineType.SHIPPING,
                null, 1, new LedgerAmounts(110, 0, 100, 10, 110), 0, 0, 1000, null);
        Instant saleOccurredAt = Instant.parse("2031-12-20T14:59:59Z");
        Instant returnOccurredAt = Instant.parse("2031-12-20T15:00:00Z");
        Instant postedAt = Instant.parse("2032-02-01T00:00:00Z");
        SaleDocument sale = SaleDocument.post(productSale.id(), productSale.orderId(), productSale.sourceShipmentId(),
                productSale.eventId(), PostingTime.recorded(saleOccurredAt, postedAt),
                product.amounts().plus(shipping.amounts()), List.of(product, shipping));
        ReturnLine productReturn = ReturnLine.reverse(CoreReturnFixture.id(), product, 1, 0,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnLine shippingReturn = ReturnLine.reverse(CoreReturnFixture.id(), shipping, 1, 0, shipping.amounts(), 0, 0);
        ReturnDocument returned = ReturnDocument.post(CoreReturnFixture.id(), sale.id(), sale.orderId(),
                sale.sourceShipmentId(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(returnOccurredAt, postedAt),
                productReturn.signedAmounts().plus(shippingReturn.signedAmounts()),
                List.of(productReturn, shippingReturn), sale, List.of());
        LocalDate firstDay = LocalDate.of(2031, 12, 20);
        LocalDate secondDay = LocalDate.of(2031, 12, 21);
        SalesSummary saleDay = new SalesSummary(new SalesGroup(SalesGrouping.DAY, "2031-12-20", "2031年12月20日"),
                1999, 0, 100, 210, 2309, 1, 2, 0);
        SalesSummary returnDay = new SalesSummary(new SalesGroup(SalesGrouping.DAY, "2031-12-21", "2031年12月21日"),
                0, -999, -100, -110, -1209, -1, 0, -1);

        MarginSummary saleDayMargin = new MarginSummary(saleDay.group(), new MarginAmounts(1999, 1200, 0));
        MarginSummary returnDayMargin = new MarginSummary(returnDay.group(), new MarginAmounts(-999, -600, 600));

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            try {
                storeSale(fixture, sale);
                storeReturn(fixture, sale, returned, 3);
                Assertions.assertThat(margins.findDailySummariesByBusinessDateBetween(firstDay, secondDay))
                        .containsExactly(saleDayMargin, returnDayMargin);
                Assertions.assertThat(margins.findDailySummariesByBusinessDateBetween(firstDay, firstDay)).containsExactly(saleDayMargin);
                Assertions.assertThat(margins.findDailySummariesByBusinessDateBetween(secondDay, secondDay)).containsExactly(returnDayMargin);
                Assertions.assertThat(margins.findDailySummariesByBusinessDateBetween(firstDay.minusDays(1), firstDay.minusDays(1)))
                        .isEmpty();
                Assertions.assertThat(summaries.findDailySummariesByBusinessDateBetween(firstDay, secondDay))
                        .containsExactly(saleDay, returnDay);
                Assertions.assertThat(summaries.findDailySummariesByBusinessDateBetween(firstDay, firstDay)).containsExactly(saleDay);
                Assertions.assertThat(summaries.findDailySummariesByBusinessDateBetween(secondDay, secondDay)).containsExactly(returnDay);
                Assertions.assertThat(summaries.findDailySummariesByBusinessDateBetween(firstDay.minusDays(1), firstDay.minusDays(1)))
                        .isEmpty();
            } finally {
                status.setRollbackOnly();
            }
        });
        Assertions.assertThat(summaries.findDailySummariesByBusinessDateBetween(firstDay, secondDay)).isEmpty();
        Assertions.assertThat(margins.findDailySummariesByBusinessDateBetween(firstDay, secondDay)).isEmpty();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Fixture synchronization timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fixture interrupted", exception);
        }
    }

    private static CorePersistenceFixture fixture() {
        return new CorePersistenceFixture(System.getenv("CORE_JDBC_TEST_MARKER"));
    }

    private static void storeSale(CorePersistenceFixture fixture, SaleDocument sale) {
        fixture.transactionTemplate.executeWithoutResult(status -> {
            fixture.jdbcClient.sql("""
                    INSERT INTO core.order_event_progresses (order_id, last_sequence, state, updated_at)
                    VALUES (:orderId, 2, 'SHIPPED', :time)
                    """).param("orderId", sale.orderId()).param("time", NOW).update();
            fixture.jdbcClient.sql("""
                    INSERT INTO core.inbound_events
                        (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                    VALUES (:eventId, :orderId, 1, :key, :hash, 'OrderAccepted', :time),
                           (:shipmentEventId, :orderId, 2, :shipmentKey, :hash, 'OrderShipped', :time)
                    """).param("eventId", UUID.randomUUID()).param("orderId", sale.orderId())
                    .param("key", UUID.randomUUID().toString()).param("shipmentEventId", sale.eventId())
                    .param("shipmentKey", UUID.randomUUID().toString()).param("hash", new byte[32])
                    .param("time", NOW).update();
            fixture.repository.save(sale);
        });
    }

    private static void storeReturn(CorePersistenceFixture fixture, SaleDocument sale, ReturnDocument document, long sequence) {
        fixture.transactionTemplate.executeWithoutResult(status -> {
            List<ReturnDocument> prior = fixture.returnRepository.findBySaleDocumentIdForUpdate(sale.id());
            document.validateAgainst(fixture.repository.findById(sale.id()).orElseThrow(), prior);
            insertReturnInbound(fixture, document, sequence);
            fixture.returnRepository.save(document);
        });
    }

    private static void insertReturnInbound(CorePersistenceFixture fixture, ReturnDocument document, long sequence) {
        fixture.jdbcClient.sql("""
                INSERT INTO core.inbound_events
                    (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                VALUES (:eventId, :orderId, :sequence, :key, :hash, 'ReturnRefunded', :time)
                """).param("eventId", document.eventId()).param("orderId", document.orderId())
                .param("sequence", sequence).param("key", UUID.randomUUID().toString())
                .param("hash", new byte[32]).param("time", NOW).update();
    }
}
