package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryReservationDao;
import com.netakiryosuke.inventory.infrastructure.dto.InventoryReservationRow;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcInventoryReservationRepositoryTest {
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final Instant EXPIRES_AT = CREATED_AT.plusSeconds(900);
    private final ReservationId reservationId = new ReservationId(UUID.randomUUID());
    private final CheckoutId checkoutId = new CheckoutId(UUID.randomUUID());
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final InventoryReservationDao dao = Mockito.mock(InventoryReservationDao.class);
    private final JdbcInventoryReservationRepository repository = new JdbcInventoryReservationRepository(dao, Mockito.mock(DataSource.class));

    @Test
    @DisplayName("予約IDとCheckout IDの照会で保存済み未評価状態を復元しDomainで期限評価する")
    void restoresReservationByBothIdentifiers() {
        // Given
        InventoryReservationRow row = row("HELD", skuId.value(), 3L);
        Mockito.when(dao.selectById(reservationId.value())).thenReturn(List.of(row));
        Mockito.when(dao.selectByCheckoutId(checkoutId.value())).thenReturn(List.of(row));
        InventoryReservation expected = new InventoryReservation(reservationId, checkoutId, null,
                InventoryReservationState.HELD, List.of(new InventoryReservationLine(skuId, 3)),
                CREATED_AT, EXPIRES_AT, 7, null);

        // When
        InventoryReservation byId = repository.findById(reservationId).orElseThrow();

        // Then
        Assertions.assertThat(byId).isEqualTo(expected);
        Assertions.assertThat(byId.evaluatedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(byId::evaluatedState);
        InventoryReservation evaluated = byId.evaluate(EXPIRES_AT);
        Assertions.assertThat(evaluated.state()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(evaluated.evaluatedAt()).isEqualTo(EXPIRES_AT);
        Assertions.assertThat(byId.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(byId.evaluatedAt()).isNull();
        Assertions.assertThat(repository.findByCheckoutId(checkoutId)).contains(expected);
        Mockito.verify(dao).selectById(reservationId.value());
        Mockito.verify(dao).selectByCheckoutId(checkoutId.value());
        Mockito.verifyNoMoreInteractions(dao);
    }

    @Test
    @DisplayName("存在しない識別子には架空の予約を返さない")
    void returnsEmptyWhenMissing() {
        // Given
        Mockito.when(dao.selectById(reservationId.value())).thenReturn(List.of());
        Mockito.when(dao.selectByCheckoutId(checkoutId.value())).thenReturn(List.of());

        // When・Then
        Assertions.assertThat(repository.findById(reservationId)).isEmpty();
        Assertions.assertThat(repository.findByCheckoutId(checkoutId)).isEmpty();
    }

    @Test
    @DisplayName("明細なしの親行・数量欠損・未知状態は成功として復元しない")
    void rejectsMalformedStoredRows() {
        // Given
        Mockito.when(dao.selectById(reservationId.value())).thenReturn(
                List.of(row("HELD", null, null)),
                List.of(row("HELD", skuId.value(), null)),
                List.of(row("UNKNOWN", skuId.value(), 1L)));

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                repository.findById(reservationId));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                repository.findById(reservationId));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                repository.findById(reservationId));
    }

    @Test
    @DisplayName("SKU群から予約を一括取得し、対象外SKUも含む同一予約の全明細を復元する")
    void restoresFullReservationsBySkuIds() {
        // Given
        SkuId otherSkuId = new SkuId(UUID.randomUUID());
        ReservationId otherReservationId = new ReservationId(UUID.randomUUID());
        CheckoutId otherCheckoutId = new CheckoutId(UUID.randomUUID());
        InventoryReservationRow first = row("HELD", skuId.value(), 3L);
        InventoryReservationRow second = row("HELD", otherSkuId.value(), 4L);
        InventoryReservationRow third = new InventoryReservationRow(otherReservationId.value(),
                otherCheckoutId.value(), null, "EXPIRED", CREATED_AT.atOffset(ZoneOffset.UTC),
                EXPIRES_AT.atOffset(ZoneOffset.UTC), 8L, null, skuId.value(), 2L);
        Mockito.when(dao.selectBySkuIds(List.of(skuId.value()))).thenReturn(List.of(first, third, second));

        // When
        List<InventoryReservation> reservations = repository.findBySkuIds(List.of(skuId, skuId));

        // Then
        Assertions.assertThat(reservations).hasSize(2);
        Assertions.assertThat(reservations.getFirst().id()).isEqualTo(reservationId);
        Assertions.assertThat(reservations.getFirst().lines()).containsExactly(
                new InventoryReservationLine(skuId, 3), new InventoryReservationLine(otherSkuId, 4));
        Assertions.assertThat(reservations.getLast().id()).isEqualTo(otherReservationId);
        Assertions.assertThat(reservations.getLast().state()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(reservations).allSatisfy(item -> Assertions.assertThat(item.evaluatedAt()).isNull());
        Assertions.assertThat(repository.findBySkuIds(List.of())).isEmpty();
        Mockito.verify(dao).selectBySkuIds(List.of(skuId.value()));
        Mockito.verifyNoMoreInteractions(dao);
    }

    private InventoryReservationRow row(String state, UUID lineSkuId, Long quantity) {
        return new InventoryReservationRow(reservationId.value(), checkoutId.value(), null, state,
                CREATED_AT.atOffset(ZoneOffset.UTC), EXPIRES_AT.atOffset(ZoneOffset.UTC), 7L, null,
                lineSkuId, quantity);
    }
}
