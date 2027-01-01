package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.support.CorePersistenceFixture;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.UnexpectedRollbackException;

@EnabledIfEnvironmentVariable(named = "CORE_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcSaleDocumentRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");

    @Test
    @DisplayName("売上伝票と固定原価明細を同じ取込TXで保存・復元する")
    void savesAndRestores() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument document = document();

        // When
        fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, document);
            fixture.repository.save(document);
        });

        // Then
        Assertions.assertThat(fixture.repository.findById(document.id())).contains(document);
    }

    @Test
    @DisplayName("元注文・出荷IDの完全一致で伝票を復元し別注文出荷との混合を拒否する")
    void findsOnlyMatchingOrderAndShipment() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument first = document();
        SaleDocument second = document();
        fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, first);
            fixture.repository.save(first);
            inbound(fixture, second);
            fixture.repository.save(second);
        });

        // When
        Optional<SaleDocument> firstResult = fixture.repository.findByOrderIdAndSourceShipmentId(
                first.orderId(), first.sourceShipmentId());
        Optional<SaleDocument> secondResult = fixture.repository.findByOrderIdAndSourceShipmentId(
                second.orderId(), second.sourceShipmentId());
        Optional<SaleDocument> crossedFirst = fixture.repository.findByOrderIdAndSourceShipmentId(
                first.orderId(), second.sourceShipmentId());
        Optional<SaleDocument> crossedSecond = fixture.repository.findByOrderIdAndSourceShipmentId(
                second.orderId(), first.sourceShipmentId());
        Optional<SaleDocument> unknown = fixture.repository.findByOrderIdAndSourceShipmentId(
                UUID.randomUUID(), UUID.randomUUID());

        // Then
        Assertions.assertThat(firstResult).contains(first);
        Assertions.assertThat(secondResult).contains(second);
        Assertions.assertThat(crossedFirst).isEmpty();
        Assertions.assertThat(crossedSecond).isEmpty();
        Assertions.assertThat(unknown).isEmpty();
    }

    @Test
    @DisplayName("呼出側TX失敗時に受信記録と売上・明細をロールバックする")
    void rollsBack() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument document = document();

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, document);
            fixture.repository.save(document);
            throw new IllegalStateException("Synthetic rollback");
        })).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.repository.findById(document.id())).isEmpty();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", document.eventId()).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("受信記録のない伝票と業務TX外の保存を拒否する")
    void rejectsMissingInboundAndTransaction() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument document = document();

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.repository.save(document))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(
                status -> fixture.repository.save(document))).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(fixture.repository.findById(document.id())).isEmpty();
    }

    @Test
    @DisplayName("同一業務の伝票二重登録を拒否する")
    void rejectsDuplicate() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument document = document();
        fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, document);
            fixture.repository.save(document);
        });

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(
                status -> fixture.repository.save(document))).isInstanceOf(DataAccessException.class);
        Assertions.assertThat(fixture.repository.findById(document.id())).contains(document);
    }

    @Test
    @DisplayName("明細IDの逆順入力でも保存結果と復元結果は一致する")
    void normalizesLineOrder() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument original = document();
        SaleLine product = original.lines().getFirst();
        SaleLine shipping = new SaleLine(new UUID(0x0195f8ab12347001L, 0x8000000000000001L),
                UUID.randomUUID(), SaleLineType.SHIPPING, null, 1, new LedgerAmounts(100, 0, 100, 0, 100),
                0, 0, 0, null);
        SaleDocument reversed = SaleDocument.post(original.id(), original.orderId(), original.sourceShipmentId(),
                original.eventId(), original.postingTime(), original.amounts().plus(shipping.amounts()),
                List.of(shipping, product));

        // When
        SaleDocument saved = fixture.transactionTemplate.execute(status -> {
            inbound(fixture, reversed);
            return fixture.repository.save(reversed);
        });

        // Then
        Assertions.assertThat(fixture.repository.findById(reversed.id())).contains(saved);
        Assertions.assertThat(saved.lines()).containsExactly(product, shipping);
    }

    @Test
    @DisplayName("明細重複の途中例外を捕捉しても受信記録と伝票をロールバックする")
    void rollsBackWhenCallerCatchesLineFailure() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument original = document();
        fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, original);
            fixture.repository.save(original);
        });
        SaleDocument other = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                original.postingTime(), original.amounts(), original.lines());

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, other);
            Assertions.assertThatThrownBy(() -> fixture.repository.save(other)).isInstanceOf(DataAccessException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.repository.findById(other.id())).isEmpty();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", other.eventId()).query(Long.class).single()).isZero();
        Assertions.assertThat(fixture.repository.findById(original.id())).contains(original);
    }

    @Test
    @DisplayName("別注文の取込記録を流用せず、捕捉された不一致もロールバックする")
    void rejectsMismatchedInbound() {
        // Given
        CorePersistenceFixture fixture = fixture();
        SaleDocument actual = document();
        SaleDocument mismatch = SaleDocument.post(id(), UUID.randomUUID(), actual.sourceShipmentId(),
                actual.eventId(), actual.postingTime(), actual.amounts(), actual.lines());

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> {
            inbound(fixture, actual);
            Assertions.assertThatThrownBy(() -> fixture.repository.save(mismatch)).isInstanceOf(IllegalStateException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);
        Assertions.assertThat(fixture.repository.findById(mismatch.id())).isEmpty();
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM core.inbound_events WHERE event_id = :id
                """).param("id", actual.eventId()).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("別DataSourceの業務TXを流用できない")
    void rejectsWrongDataSource() {
        // Given
        CorePersistenceFixture fixture = fixture();
        CorePersistenceFixture other = fixture();
        SaleDocument document = document();

        // When・Then
        other.transactionTemplate.executeWithoutResult(status ->
                Assertions.assertThatThrownBy(() -> fixture.repository.save(document))
                        .isInstanceOf(IllegalTransactionStateException.class));
        Assertions.assertThat(fixture.repository.findById(document.id())).isEmpty();
    }

    private static CorePersistenceFixture fixture() {
        return new CorePersistenceFixture(System.getenv("CORE_JDBC_TEST_MARKER"));
    }

    private static SaleDocument document() {
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        return SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
    }

    private static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }

    private static void inbound(CorePersistenceFixture fixture, SaleDocument document) {
        OffsetDateTime time = NOW.atOffset(ZoneOffset.UTC);
        fixture.jdbcClient.sql("""
                INSERT INTO core.order_event_progresses (order_id, last_sequence, state, updated_at)
                VALUES (:orderId, 2, 'SHIPPED', :time)
                """).param("orderId", document.orderId()).param("time", time).update();
        fixture.jdbcClient.sql("""
                INSERT INTO core.inbound_events
                    (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                VALUES (:eventId, :orderId, 1, :key, :hash, 'OrderAccepted', :time),
                       (:shipmentEventId, :orderId, 2, :shipmentKey, :hash, 'OrderShipped', :time)
                """).param("eventId", UUID.randomUUID()).param("orderId", document.orderId())
                .param("key", UUID.randomUUID().toString()).param("shipmentEventId", document.eventId())
                .param("shipmentKey", UUID.randomUUID().toString()).param("hash", new byte[32]).param("time", time).update();
    }
}
