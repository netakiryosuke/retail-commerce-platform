package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.EcPrice;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EcPriceDomainServiceTest {
    private static final Instant FROM = Instant.parse("2027-04-01T00:00:00Z");
    private static final Instant BOUNDARY = Instant.parse("2027-04-02T00:00:00Z");
    private static final Instant LATER = Instant.parse("2027-04-03T00:00:00Z");
    private final UUID ecProductId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final EcPriceDomainService ecPriceDomainService = new EcPriceDomainService();

    @Test
    @DisplayName("順不同の価格版でも隣接半開区間と末尾OPENを許容し元の集合を変更しない")
    void validatesAdjacentPeriods() {
        // Given
        EcPrice first = price(FROM, BOUNDARY);
        EcPrice second = price(BOUNDARY, LATER);
        EcPrice open = price(LATER, null);
        List<EcPrice> prices = new ArrayList<>(List.of(open, first, second));

        // When
        ecPriceDomainService.validatePeriods(ecProductId, skuId, prices);

        // Then
        Assertions.assertThat(prices).containsExactly(open, first, second);
    }

    @Test
    @DisplayName("価格なしまたは期間の欠損を補完せず、集合の重複検証として受け入れる")
    void permitsEmptyHistoryAndGaps() {
        // Given
        EcPrice first = price(FROM, BOUNDARY);
        EcPrice later = price(LATER, null);

        // When
        // Then
        Assertions.assertThatCode(() -> ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of()))
                .doesNotThrowAnyException();
        Assertions.assertThatCode(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(first, later)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("同じ開始、部分重複、包含区間を拒否し内税・外税でも期間重複を許さない")
    void rejectsOverlaps() {
        // Given
        EcPrice first = price(FROM, BOUNDARY);
        EcPrice sameStart = price(FROM, LATER);
        EcPrice overlap = new EcPrice(UUID.randomUUID(), ecProductId, skuId, 100, PriceType.EXCLUSIVE,
                BOUNDARY.minusNanos(1000), LATER, 0);
        EcPrice enclosed = price(FROM.plusSeconds(1), BOUNDARY.minusSeconds(1));

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(sameStart, first)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(overlap, first)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(enclosed, first)));
    }

    @Test
    @DisplayName("OPEN価格版の後続期間と複数OPENを拒否する")
    void rejectsOpenOverlap() {
        // Given
        EcPrice open = price(FROM, null);
        EcPrice finite = price(BOUNDARY, LATER);
        EcPrice anotherOpen = price(LATER, null);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(finite, open)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(anotherOpen, open)));
    }

    @Test
    @DisplayName("価格版が別EC商品・別SKUに属する場合と同一価格版IDの重複を拒否する")
    void rejectsForeignOrDuplicateVersions() {
        // Given
        EcPrice original = price(FROM, BOUNDARY);
        EcPrice anotherProduct = new EcPrice(UUID.randomUUID(), UUID.randomUUID(), skuId, 100,
                PriceType.INCLUSIVE, BOUNDARY, LATER, 0);
        EcPrice anotherSku = new EcPrice(UUID.randomUUID(), ecProductId, UUID.randomUUID(), 100,
                PriceType.INCLUSIVE, BOUNDARY, LATER, 0);
        EcPrice duplicateId = new EcPrice(original.id(), ecProductId, skuId, 100, PriceType.INCLUSIVE,
                BOUNDARY, LATER, 1);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(original, anotherProduct)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(original, anotherSku)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, List.of(original, duplicateId)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                ecPriceDomainService.validatePeriods(ecProductId, skuId, Arrays.asList(original, null)));
    }

    @Test
    @DisplayName("有効版の開始境界を選び、空白期間と価格未登録時に失敗する")
    void resolvesOnlyEffectiveVersion() {
        // Given
        EcPrice first = price(FROM, BOUNDARY);
        EcPrice another = price(LATER, null);
        List<EcPrice> prices = List.of(another, first);

        // When・Then
        Assertions.assertThat(ecPriceDomainService.resolveEffectivePrice(ecProductId, skuId, FROM, prices))
                .isEqualTo(first);
        Assertions.assertThat(ecPriceDomainService.resolveEffectivePrice(ecProductId, skuId, LATER, prices))
                .isEqualTo(another);
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                ecPriceDomainService.resolveEffectivePrice(ecProductId, skuId, BOUNDARY, prices));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                ecPriceDomainService.resolveEffectivePrice(ecProductId, skuId, FROM, List.of()));
    }

    private EcPrice price(Instant effectiveFrom, Instant effectiveTo) {
        return new EcPrice(UUID.randomUUID(), ecProductId, skuId, 100, PriceType.INCLUSIVE,
                effectiveFrom, effectiveTo, 0);
    }
}
