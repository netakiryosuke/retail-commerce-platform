package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckoutLineTest {
    private final UUID checkoutId = UUID.randomUUID();
    private final UUID lineId = UUID.randomUUID();
    private final UUID cartId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();
    private final UUID priceVersionId = UUID.randomUUID();
    private final UUID taxVersionId = UUID.randomUUID();
    private static final long MAX_AMOUNT = 9_007_199_254_740_991L;

    @Test
    @DisplayName("見積成立時の識別子、名称、採用版、価格・税区分および配賦額を保持する")
    void preservesQuoteSnapshot() {
        // Given
        // When
        CheckoutLine line = line(true, true, true, true, 1000, 100, 900, 82, 818, 8);
        // Then
        Assertions.assertThat(line.checkoutId()).isEqualTo(checkoutId);
        Assertions.assertThat(line.lineId()).isEqualTo(lineId);
        Assertions.assertThat(line.cartId()).isEqualTo(cartId);
        Assertions.assertThat(line.skuId()).isEqualTo(skuId);
        Assertions.assertThat(line.commonCategoryId()).isEqualTo(categoryId);
        Assertions.assertThat(line.categoryName()).isEqualTo("分類");
        Assertions.assertThat(line.skuName()).isEqualTo("商品");
        Assertions.assertThat(line.quantity()).isEqualTo(1);
        Assertions.assertThat(line.cartLineVersion()).isEqualTo(2);
        Assertions.assertThat(line.productVersion()).isEqualTo(3);
        Assertions.assertThat(line.priceVersionId()).isEqualTo(priceVersionId);
        Assertions.assertThat(line.taxVersionId()).isEqualTo(taxVersionId);
        Assertions.assertThat(line.pointRuleVersion()).isEqualTo("demo-v1");
        Assertions.assertThat(line.priceYen()).isEqualTo(1000);
        Assertions.assertThat(line.priceType()).isEqualTo(PriceType.INCLUSIVE);
        Assertions.assertThat(line.quoteTaxRateBps()).isEqualTo(1000);
        Assertions.assertThat(line.grossAmount()).isEqualTo(1000);
        Assertions.assertThat(line.usedPoints()).isEqualTo(100);
        Assertions.assertThat(line.chargeAmount()).isEqualTo(900);
        Assertions.assertThat(line.taxAmount()).isEqualTo(82);
        Assertions.assertThat(line.netAmount()).isEqualTo(818);
        Assertions.assertThat(line.estimatedEarnedPoints()).isEqualTo(8);
    }

    @Test
    @DisplayName("付与可否と利用可否はそれぞれ共通・ECの両方が許可した場合のみ真となる")
    void combinesPointFlagsIndependently() {
        // Given
        // When
        for (boolean commonEarn : new boolean[]{false, true}) {
            for (boolean commonRedeem : new boolean[]{false, true}) {
                for (boolean ecEarn : new boolean[]{false, true}) {
                    for (boolean ecRedeem : new boolean[]{false, true}) {
                        CheckoutLine line = line(commonEarn, commonRedeem, ecEarn, ecRedeem,
                                1000, 0, 1000, 91, 909, 0);
                        // Then
                        Assertions.assertThat(line.commonPointEarnAllowed()).isEqualTo(commonEarn);
                        Assertions.assertThat(line.commonPointRedeemAllowed()).isEqualTo(commonRedeem);
                        Assertions.assertThat(line.ecPointEarnAllowed()).isEqualTo(ecEarn);
                        Assertions.assertThat(line.ecPointRedeemAllowed()).isEqualTo(ecRedeem);
                        Assertions.assertThat(line.pointEarnAllowed()).isEqualTo(commonEarn && ecEarn);
                        Assertions.assertThat(line.pointRedeemAllowed()).isEqualTo(commonRedeem && ecRedeem);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("利用不可商品のポイント値引、付与不可商品の付与見込および金額不整合を拒否する")
    void rejectsInconsistentAmountsAndEligibility() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, false, true, true, 1000, 100, 900, 82, 818, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, false, 1000, 100, 900, 82, 818, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(false, true, true, true, 1000, 100, 900, 82, 818, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, false, true, 1000, 100, 900, 82, 818, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 1001, 0, 0, 0, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 100, 901, 82, 819, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 100, 900, 901, 0, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 100, 900, 82, 817, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 1000, 0, 0, 0, 1));
    }

    @Test
    @DisplayName("税率別集計からの切捨て又は端数配賦を許し、配賦可能範囲外を拒否する")
    void validatesOnlyLocalTaxAllocation() {
        // Given
        // When
        CheckoutLine floor = line(true, true, true, true, 1000, 100, 900, 81, 819, 8);
        CheckoutLine ceiling = line(true, true, true, true, 1000, 100, 900, 82, 818, 8);
        // Then
        Assertions.assertThat(floor.taxAmount()).isEqualTo(81);
        Assertions.assertThat(ceiling.taxAmount()).isEqualTo(82);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 100, 900, 80, 820, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 100, 900, 83, 817, 8));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 890, 110, 11, 99, 0));
    }

    @Test
    @DisplayName("金額の上限とゼロを正確に保持し、負数と上限超過を拒否する")
    void validatesNumericBoundaries() {
        // Given
        // When
        CheckoutLine max = snapshot(categoryId, "分類", "商品", 1, priceVersionId, taxVersionId,
                "demo-v1", 10000, MAX_AMOUNT, MAX_AMOUNT, MAX_AMOUNT / 2, MAX_AMOUNT - MAX_AMOUNT / 2);
        CheckoutLine zero = line(true, true, true, true, 0, 0, 0, 0, 0, 0);
        // Then
        Assertions.assertThat(max.grossAmount()).isEqualTo(MAX_AMOUNT);
        Assertions.assertThat(zero.chargeAmount()).isZero();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 0, priceVersionId, taxVersionId, "demo-v1",
                        1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", MAX_AMOUNT + 1, priceVersionId, taxVersionId, "demo-v1",
                        1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 1, priceVersionId, taxVersionId, "demo-v1",
                        10001, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 1, priceVersionId, taxVersionId, "demo-v1",
                        1000, MAX_AMOUNT + 1, MAX_AMOUNT + 1, 0, MAX_AMOUNT + 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, -1, 1001, 91, 910, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                line(true, true, true, true, 1000, 100, 900, 82, 818, MAX_AMOUNT + 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 1, priceVersionId, taxVersionId, "demo-v1",
                        0, 1000, 1000, 1, 999));
    }

    @Test
    @DisplayName("名称・版の欠損や不正文字を拒否し、Unicode上限の値を変更しない")
    void validatesRequiredSnapshotFields() {
        // Given
        String boundary = "𠮷".repeat(200);
        // When
        CheckoutLine line = snapshot(categoryId, boundary, boundary, 1, priceVersionId, taxVersionId, boundary,
                1000, 1000, 1000, 91, 909);
        // Then
        Assertions.assertThat(line.categoryName()).isEqualTo(boundary);
        Assertions.assertThat(line.skuName()).isEqualTo(boundary);
        Assertions.assertThat(line.pointRuleVersion()).isEqualTo(boundary);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(null, "分類", "商品", 1, priceVersionId, taxVersionId, "demo-v1", 1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, null, "商品", 1, priceVersionId, taxVersionId, "demo-v1", 1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "", 1, priceVersionId, taxVersionId, "demo-v1", 1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, boundary + "𠮷", "商品", 1, priceVersionId, taxVersionId, "demo-v1", 1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品" + Character.toString(0), 1, priceVersionId, taxVersionId, "demo-v1",
                        1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 1, null, taxVersionId, "demo-v1", 1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 1, priceVersionId, null, "demo-v1", 1000, 1000, 1000, 91, 909));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(categoryId, "分類", "商品", 1, priceVersionId, taxVersionId, String.valueOf(Character.MIN_HIGH_SURROGATE),
                        1000, 1000, 1000, 91, 909));
    }

    private CheckoutLine line(boolean commonEarn, boolean commonRedeem, boolean ecEarn, boolean ecRedeem,
            long gross, long used, long charge, long tax, long net, long earned) {
        return new CheckoutLine(checkoutId, lineId, cartId, skuId, 1, 2, categoryId, "分類", "商品", 3,
                gross, PriceType.INCLUSIVE, priceVersionId, taxVersionId, "demo-v1", 1000,
                commonEarn, commonRedeem, ecEarn, ecRedeem, gross, used, charge, tax, net, earned);
    }

    private CheckoutLine snapshot(UUID commonCategoryId, String categoryName, String skuName, long quantity,
            UUID adoptedPriceVersion, UUID adoptedTaxVersion, String ruleVersion, int rate, long unitPrice,
            long gross, long tax, long net) {
        return new CheckoutLine(checkoutId, lineId, cartId, skuId, quantity, 0, commonCategoryId, categoryName,
                skuName, 0, unitPrice, PriceType.INCLUSIVE, adoptedPriceVersion, adoptedTaxVersion, ruleVersion,
                rate, true, true, true, true, gross, 0, gross, tax, net, 0);
    }
}
