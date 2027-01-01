package com.netakiryosuke.inventory.domain.service;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryShortage;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryReservationDomainServiceTest {
    private static final Instant EVALUATED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final SkuId firstSkuId = new SkuId(UUID.randomUUID());
    private final SkuId secondSkuId = new SkuId(UUID.randomUUID());
    private final SkuId thirdSkuId = new SkuId(UUID.randomUUID());
    private final InventoryReservationDomainService inventoryReservationDomainService =
            new InventoryReservationDomainService();

    @Test
    @DisplayName("全SKUの数量が足りる場合は不足なしとし、順不同の評価を正しいSKUに対応付ける")
    void reportsNoShortages() {
        // Given
        List<InventoryReservationLine> lines = List.of(new InventoryReservationLine(firstSkuId, 2),
                new InventoryReservationLine(secondSkuId, InventoryLimits.MAX_QUANTITY));
        List<InventoryAvailability> availabilities = List.of(
                new InventoryAvailability(secondSkuId, InventoryLimits.MAX_QUANTITY, EVALUATED_AT),
                new InventoryAvailability(firstSkuId, 3, EVALUATED_AT));

        // When
        List<InventoryShortage> shortages =
                inventoryReservationDomainService.findShortages(lines, availabilities, EVALUATED_AT);

        // Then
        Assertions.assertThat(shortages).isEmpty();
    }

    @Test
    @DisplayName("全SKUを同じ評価時刻で比較し、未登録の明示ゼロを含む不足明細を全件返す")
    void reportsAllShortages() {
        // Given
        List<InventoryReservationLine> lines = List.of(new InventoryReservationLine(firstSkuId, 3),
                new InventoryReservationLine(secondSkuId, 2), new InventoryReservationLine(thirdSkuId, 1));
        List<InventoryAvailability> availabilities = List.of(
                new InventoryAvailability(thirdSkuId, 1, EVALUATED_AT),
                InventoryAvailability.unregistered(secondSkuId, EVALUATED_AT),
                new InventoryAvailability(firstSkuId, 1, EVALUATED_AT));

        // When
        List<InventoryShortage> shortages =
                inventoryReservationDomainService.findShortages(lines, availabilities, EVALUATED_AT);

        // Then
        Assertions.assertThat(shortages).containsExactly(new InventoryShortage(firstSkuId, 3, 1),
                new InventoryShortage(secondSkuId, 2, 0));
        Assertions.assertThatThrownBy(shortages::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("引当明細100件を許容し、空・101件・同じSKUの明細を拒否する")
    void validatesLineCollection() {
        // Given
        List<InventoryReservationLine> maximum = IntStream.range(0, 100)
                .mapToObj(index -> new InventoryReservationLine(new SkuId(UUID.randomUUID()), 1)).toList();
        List<InventoryAvailability> availabilities = maximum.stream()
                .map(line -> new InventoryAvailability(line.skuId(), 1, EVALUATED_AT)).toList();
        List<InventoryReservationLine> tooMany = IntStream.range(0, 101)
                .mapToObj(index -> new InventoryReservationLine(new SkuId(UUID.randomUUID()), 1)).toList();
        InventoryReservationLine line = new InventoryReservationLine(firstSkuId, 1);

        // When
        // Then
        Assertions.assertThat(inventoryReservationDomainService.findShortages(maximum, availabilities, EVALUATED_AT))
                .isEmpty();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(List.of(), List.of(), EVALUATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(tooMany, List.of(), EVALUATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(List.of(line, line), List.of(), EVALUATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(Arrays.asList(line, null), List.of(), EVALUATED_AT));
    }

    @Test
    @DisplayName("欠損・別SKU・重複・異なる評価時刻は在庫不足ゼロに偽装せず失敗する")
    void rejectsInconsistentAvailability() {
        // Given
        List<InventoryReservationLine> lines = List.of(new InventoryReservationLine(firstSkuId, 2),
                new InventoryReservationLine(secondSkuId, 1));
        InventoryAvailability first = new InventoryAvailability(firstSkuId, 0, EVALUATED_AT);
        InventoryAvailability foreign = new InventoryAvailability(thirdSkuId, 1, EVALUATED_AT);
        InventoryAvailability stale = new InventoryAvailability(secondSkuId, 1, EVALUATED_AT.minusSeconds(1));

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(lines, List.of(first), EVALUATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(lines, List.of(first, foreign), EVALUATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(lines, List.of(first, first), EVALUATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(lines, List.of(first, stale), EVALUATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                inventoryReservationDomainService.findShortages(lines, Arrays.asList(first, null), EVALUATED_AT));
    }
}
