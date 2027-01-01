package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderLineTest {
    private static final long MAX = 9_007_199_254_740_991L;
    private final UUID orderId = UUID.randomUUID();
    private final UUID lineId = UUID.randomUUID();
    private final UUID checkoutLineId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();
    private final UUID priceVersionId = UUID.randomUUID();

    @Test
    @DisplayName("成立時の元明細・商品・価格版・税率・ポイント配賦をそのまま保持する")
    void retainsFixedSnapshot() {
        // Given
        // When
        OrderLine line = line(lineId, "分類", "商品", 2, 100, PriceType.EXCLUSIVE, 800,
                true, true, "rule-v1", 216, 10, 10, 206);
        // Then
        Assertions.assertThat(line.orderId()).isEqualTo(orderId);
        Assertions.assertThat(line.lineId()).isEqualTo(lineId);
        Assertions.assertThat(line.sourceCheckoutLineId()).isEqualTo(checkoutLineId);
        Assertions.assertThat(line.skuId()).isEqualTo(skuId);
        Assertions.assertThat(line.commonCategoryId()).isEqualTo(categoryId);
        Assertions.assertThat(line.categoryName()).isEqualTo("分類");
        Assertions.assertThat(line.skuName()).isEqualTo("商品");
        Assertions.assertThat(line.quantity()).isEqualTo(2);
        Assertions.assertThat(line.priceYen()).isEqualTo(100);
        Assertions.assertThat(line.priceType()).isEqualTo(PriceType.EXCLUSIVE);
        Assertions.assertThat(line.adoptedPriceVersionId()).isEqualTo(priceVersionId);
        Assertions.assertThat(line.quoteTaxRateBps()).isEqualTo(800);
        Assertions.assertThat(line.pointEarnAllowed()).isTrue();
        Assertions.assertThat(line.pointRedeemAllowed()).isTrue();
        Assertions.assertThat(line.pointRuleVersion()).isEqualTo("rule-v1");
        Assertions.assertThat(line.grossAmount()).isEqualTo(216);
        Assertions.assertThat(line.usedPoints()).isEqualTo(10);
        Assertions.assertThat(line.allocatedDiscount()).isEqualTo(10);
        Assertions.assertThat(line.chargeAmount()).isEqualTo(206);
    }

    @Test
    @DisplayName("数量・金額の安全整数境界と値引後ゼロ円を保持する")
    void acceptsAmountBoundaries() {
        // Given
        // When
        OrderLine maximum = line(lineId, "分類", "商品", MAX, 1, PriceType.INCLUSIVE, 10000,
                false, true, "rule", MAX, MAX, MAX, 0);
        OrderLine maximumPrice = line(lineId, "分類", "商品", 1, MAX, PriceType.INCLUSIVE, 10000,
                false, false, "rule", MAX, 0, 0, MAX);
        OrderLine zero = line(lineId, "分類", "商品", 1, 0, PriceType.INCLUSIVE, 0,
                false, false, "rule", 0, 0, 0, 0);
        // Then
        Assertions.assertThat(maximum.quantity()).isEqualTo(MAX);
        Assertions.assertThat(maximum.chargeAmount()).isZero();
        Assertions.assertThat(maximumPrice.priceYen()).isEqualTo(MAX);
        Assertions.assertThat(maximumPrice.chargeAmount()).isEqualTo(MAX);
        Assertions.assertThat(zero.chargeAmount()).isZero();
    }

    @Test
    @DisplayName("不正な数量・価格・税率・金額範囲を生成または復元時に拒否する")
    void rejectsInvalidNumericValues() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 0, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", MAX + 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, -1,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, MAX + 1,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, -1, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 10001, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", MAX + 1, 0, 0, MAX + 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, -1, -1, 101));
    }

    @Test
    @DisplayName("使用ポイント・値引・請求額の不一致と利用不可商品の値引を拒否する")
    void rejectsInvalidPointAllocation() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 10, 20, 80));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 101, 101, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, false, "rule", 100, 10, 10, 90));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 10, 10, 91));
    }

    @Test
    @DisplayName("固定明細IDと元Checkout明細IDを別項目として保持し、必須値の欠損を拒否する")
    void retainsIdentifiersIndependently() {
        // Given
        // When
        OrderLine line = line(checkoutLineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100);
        // Then
        Assertions.assertThat(line.lineId()).isEqualTo(checkoutLineId);
        Assertions.assertThat(line.sourceCheckoutLineId()).isEqualTo(checkoutLineId);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(null, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                null, 800, true, true, "rule", 100, 0, 0, 100));
    }

    @Test
    @DisplayName("名称と業務ルール版はUnicodeコードポイント単位の上限を保持し不正文字を拒否する")
    void validatesSnapshotStrings() {
        // Given
        String boundary = "𠮷".repeat(200);
        // When
        OrderLine line = line(lineId, boundary, boundary, 1, 100, PriceType.INCLUSIVE, 800,
                true, true, boundary, 100, 0, 0, 100);
        // Then
        Assertions.assertThat(line.skuName()).isEqualTo(boundary);
        Assertions.assertThat(line.categoryName()).isEqualTo(boundary);
        Assertions.assertThat(line.pointRuleVersion()).isEqualTo(boundary);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", boundary + "𠮷", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, boundary + "𠮷", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分" + Character.toString(0) + "類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, "rule", 100, 0, 0, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> line(lineId, "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, 800, true, true, String.valueOf(Character.MIN_HIGH_SURROGATE), 100, 0, 0, 100));
    }

    private OrderLine line(UUID identifier, String categoryName, String skuName, long quantity, long priceYen,
            PriceType priceType, int quoteTaxRateBps, boolean pointEarnAllowed, boolean pointRedeemAllowed,
            String pointRuleVersion, long grossAmount, long usedPoints, long allocatedDiscount, long chargeAmount) {
        return new OrderLine(orderId, identifier, checkoutLineId, skuId, categoryId, categoryName, skuName, quantity,
                priceYen, priceType, priceVersionId, quoteTaxRateBps, pointEarnAllowed, pointRedeemAllowed,
                pointRuleVersion, grossAmount, usedPoints, allocatedDiscount, chargeAmount);
    }
}
