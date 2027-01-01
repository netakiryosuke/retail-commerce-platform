package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.EcImageLink;
import com.netakiryosuke.ec.domain.valueobject.EcSkuState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EcSkuTest {
    private static final long MAX = 9_007_199_254_740_991L;
    private final UUID ecProductId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();

    @Test
    @DisplayName("EC商品と共通SKUの識別子、保存状態、版を独立して保持する")
    void retainsStoredAttributes() {
        // Given
        EcImageLink later = new EcImageLink(UUID.randomUUID(), 7);
        EcImageLink earlier = new EcImageLink(UUID.randomUUID(), 2);
        List<EcImageLink> source = new ArrayList<>(List.of(later, earlier));

        // When
        EcSku ecSku = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, false, source, MAX);
        source.clear();

        // Then
        Assertions.assertThat(ecSku.ecProductId()).isEqualTo(ecProductId);
        Assertions.assertThat(ecSku.skuId()).isEqualTo(skuId);
        Assertions.assertThat(ecSku.state()).isEqualTo(EcSkuState.ACTIVE);
        Assertions.assertThat(ecSku.sellEnabled()).isTrue();
        Assertions.assertThat(ecSku.pointEarnAllowed()).isTrue();
        Assertions.assertThat(ecSku.pointRedeemAllowed()).isFalse();
        Assertions.assertThat(ecSku.version()).isEqualTo(MAX);
        Assertions.assertThat(ecSku.imageLinks()).containsExactly(earlier, later);
        Assertions.assertThatThrownBy(() -> ecSku.imageLinks().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("販売停止と論理廃止を区別し、廃止状態は販売フラグにかかわらずEC販売不可とする")
    void distinguishesRetirementFromSaleSuspension() {
        // Given
        EcSku active = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, List.of(), 0);
        EcSku suspended = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, false, true, true, List.of(), 1);
        EcSku retired = new EcSku(ecProductId, skuId, EcSkuState.RETIRED, true, true, true, List.of(), 2);

        // When
        // Then
        Assertions.assertThat(active.locallySellable()).isTrue();
        Assertions.assertThat(suspended.locallySellable()).isFalse();
        Assertions.assertThat(suspended.state()).isEqualTo(EcSkuState.ACTIVE);
        Assertions.assertThat(retired.locallySellable()).isFalse();
        Assertions.assertThat(retired.state()).isEqualTo(EcSkuState.RETIRED);
    }

    @Test
    @DisplayName("共通SKUのポイント制約をEC独自設定で緩和せず、付与と利用を独立に評価する")
    void combinesPointRestrictions() {
        // Given
        EcSku unrestricted = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, List.of(), 0);
        EcSku earningOnly = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, false, List.of(), 0);
        EcSku redeemingOnly = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, false, true, List.of(), 0);

        // When
        // Then
        Assertions.assertThat(unrestricted.effectivePointEarnAllowed(true)).isTrue();
        Assertions.assertThat(unrestricted.effectivePointEarnAllowed(false)).isFalse();
        Assertions.assertThat(unrestricted.effectivePointRedeemAllowed(true)).isTrue();
        Assertions.assertThat(unrestricted.effectivePointRedeemAllowed(false)).isFalse();
        Assertions.assertThat(earningOnly.effectivePointRedeemAllowed(true)).isFalse();
        Assertions.assertThat(earningOnly.effectivePointRedeemAllowed(false)).isFalse();
        Assertions.assertThat(redeemingOnly.effectivePointEarnAllowed(true)).isFalse();
        Assertions.assertThat(redeemingOnly.effectivePointEarnAllowed(false)).isFalse();
    }

    @Test
    @DisplayName("画像リンクは空と100件を許容し、保存位置の空きを維持する")
    void acceptsImageLinkBoundaries() {
        // Given
        List<EcImageLink> links = IntStream.range(0, 100)
                .mapToObj(index -> new EcImageLink(UUID.randomUUID(), index * 2)).toList();

        // When
        EcSku empty = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, false, false, false, List.of(), 0);
        EcSku maximum = new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, false, false, false, links, 0);

        // Then
        Assertions.assertThat(empty.imageLinks()).isEmpty();
        Assertions.assertThat(maximum.imageLinks()).hasSize(100).containsExactlyElementsOf(links);
        Assertions.assertThat(maximum.imageLinks().getLast().position()).isEqualTo(198);
    }

    @Test
    @DisplayName("必須識別子・状態・画像リンク・保存位置・版の不整合を直接生成時にも拒否する")
    void rejectsInvalidState() {
        // Given
        EcImageLink first = new EcImageLink(UUID.randomUUID(), 1);
        EcImageLink second = new EcImageLink(UUID.randomUUID(), 1);
        List<EcImageLink> tooMany = IntStream.range(0, 101)
                .mapToObj(index -> new EcImageLink(UUID.randomUUID(), index)).toList();

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(null, skuId, EcSkuState.ACTIVE, true, true, true, List.of(), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, null, EcSkuState.ACTIVE, true, true, true, List.of(), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, null, true, true, true, List.of(), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, null, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, Arrays.asList(first, null), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, List.of(first, second), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, tooMany, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, List.of(), -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcSku(ecProductId, skuId, EcSkuState.ACTIVE, true, true, true, List.of(), MAX + 1));
    }
}
