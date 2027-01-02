package com.netakiryosuke.inventory.domain.service;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryDomainServiceTest {
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EXPIRES_AT = CREATED_AT.plusSeconds(900);
    private final InventoryDomainService inventoryDomainService = new InventoryDomainService();
    private final SkuId first = new SkuId(UUID.randomUUID());
    private final SkuId second = new SkuId(UUID.randomUUID());
    private final SkuId missing = new SkuId(UUID.randomUUID());

    @Test
    @DisplayName("対象順に全SKUを返し、期限境界・正式引当・未登録を同時評価する")
    void evaluatesAllTargetSkus() {
        // Given
        InventoryReservation held = reservation(InventoryReservationState.HELD, first, 2);
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED, second, 3);
        List<Inventory> inventories = List.of(balance(second, 10), balance(first, 8));
        List<SkuId> targets = List.of(first, missing, second);
        Instant beforeExpiry = EXPIRES_AT.minusNanos(1000);
        // When
        List<InventoryAvailability> before = inventoryDomainService.evaluateAvailabilities(targets,
                inventories, List.of(held, committed), beforeExpiry);
        List<InventoryAvailability> at = inventoryDomainService.evaluateAvailabilities(targets,
                inventories, List.of(held, committed), EXPIRES_AT);
        // Then
        Assertions.assertThat(before).containsExactly(new InventoryAvailability(first, 6, beforeExpiry),
                InventoryAvailability.unregistered(missing, beforeExpiry),
                new InventoryAvailability(second, 7, beforeExpiry));
        Assertions.assertThat(at).containsExactly(new InventoryAvailability(first, 8, EXPIRES_AT),
                InventoryAvailability.unregistered(missing, EXPIRES_AT),
                new InventoryAvailability(second, 7, EXPIRES_AT));
        Assertions.assertThat(held.evaluatedAt()).isNull();
        Assertions.assertThat(inventories).allSatisfy(inventory -> Assertions.assertThat(inventory.evaluatedAt()).isNull());
    }

    @Test
    @DisplayName("全SKU未登録でも明示的なゼロを返す")
    void returnsZeroForUnregisteredSkus() {
        // Given
        List<SkuId> skuIds = IntStream.range(0, 100).mapToObj(index -> new SkuId(UUID.randomUUID())).toList();
        // When
        List<InventoryAvailability> result = inventoryDomainService.evaluateAvailabilities(
                skuIds, List.of(), List.of(), EXPIRES_AT);
        // Then
        Assertions.assertThat(result).containsExactlyElementsOf(skuIds.stream()
                .map(skuId -> InventoryAvailability.unregistered(skuId, EXPIRES_AT)).toList());
    }

    @Test
    @DisplayName("空・101件・null・重複SKUを拒否する")
    void rejectsInvalidTargets() {
        // Given
        List<SkuId> tooMany = IntStream.range(0, 101).mapToObj(index -> new SkuId(UUID.randomUUID())).toList();
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> inventoryDomainService.validateSkuIds(null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> inventoryDomainService.validateSkuIds(List.of()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> inventoryDomainService.validateSkuIds(tooMany));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> inventoryDomainService.validateSkuIds(List.of(first, first)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> inventoryDomainService.validateSkuIds(Arrays.asList(first, null)));
    }

    @Test
    @DisplayName("残高・予約の重複や別SKU、残高欠落を成功として扱わない")
    void rejectsInconsistentStoredFacts() {
        // Given
        Inventory inventory = balance(first, 8);
        InventoryReservation held = reservation(InventoryReservationState.HELD, first, 2);
        InventoryReservation orphan = reservation(InventoryReservationState.HELD, missing, 1);
        InventoryReservation unrelated = reservation(InventoryReservationState.HELD, second, 1);
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> inventoryDomainService.evaluateAvailabilities(
                List.of(first), List.of(inventory, inventory), List.of(), CREATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> inventoryDomainService.evaluateAvailabilities(
                List.of(first), List.of(balance(second, 4)), List.of(), CREATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> inventoryDomainService.evaluateAvailabilities(
                List.of(first), List.of(inventory), List.of(held, held), CREATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> inventoryDomainService.evaluateAvailabilities(
                List.of(first, missing), List.of(inventory), List.of(orphan), CREATED_AT));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> inventoryDomainService.evaluateAvailabilities(
                List.of(first), List.of(inventory), List.of(unrelated), CREATED_AT));
    }

    @Test
    @DisplayName("引当数量が残高を超える矛盾は販売可能数ゼロに変換しない")
    void rejectsOverReservation() {
        // Given
        InventoryReservation reservation = reservation(InventoryReservationState.HELD, first, 9);
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> inventoryDomainService.evaluateAvailabilities(
                List.of(first), List.of(balance(first, 8)), List.of(reservation), CREATED_AT));
    }

    private Inventory balance(SkuId skuId, long onHand) {
        return new Inventory(skuId, onHand, 0, CREATED_AT);
    }

    private InventoryReservation reservation(InventoryReservationState state, SkuId skuId, long quantity) {
        return new InventoryReservation(new ReservationId(UUID.randomUUID()), new CheckoutId(UUID.randomUUID()),
                state == InventoryReservationState.COMMITTED ? new OrderId(UUID.randomUUID()) : null,
                state, List.of(new InventoryReservationLine(skuId, quantity)), CREATED_AT, EXPIRES_AT, 0, null);
    }
}
