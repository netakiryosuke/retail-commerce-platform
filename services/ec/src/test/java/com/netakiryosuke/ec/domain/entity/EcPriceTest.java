package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EcPriceTest {
    private static final long MAX = 9_007_199_254_740_991L;
    private static final Instant FROM = Instant.parse("2027-04-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2027-04-02T00:00:00Z");
    private final UUID priceId = UUID.randomUUID();
    private final UUID ecProductId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();

    @Test
    @DisplayName("価格版とEC商品・共通SKUの識別子、内税価格の保存値を保持する")
    void retainsPriceVersion() {
        // Given
        // When
        EcPrice ecPrice = new EcPrice(priceId, ecProductId, skuId, 1200, PriceType.INCLUSIVE, FROM, TO, 5);

        // Then
        Assertions.assertThat(ecPrice.id()).isEqualTo(priceId);
        Assertions.assertThat(ecPrice.ecProductId()).isEqualTo(ecProductId);
        Assertions.assertThat(ecPrice.skuId()).isEqualTo(skuId);
        Assertions.assertThat(ecPrice.amount()).isEqualTo(1200);
        Assertions.assertThat(ecPrice.priceType()).isEqualTo(PriceType.INCLUSIVE);
        Assertions.assertThat(ecPrice.effectiveFrom()).isEqualTo(FROM);
        Assertions.assertThat(ecPrice.effectiveTo()).isEqualTo(TO);
        Assertions.assertThat(ecPrice.version()).isEqualTo(5);
    }

    @Test
    @DisplayName("外税価格を税換算せずに保持し、ゼロ円と安全整数上限を許容する")
    void acceptsAmountAndVersionBoundaries() {
        // Given
        // When
        EcPrice zero = new EcPrice(priceId, ecProductId, skuId, 0, PriceType.EXCLUSIVE, FROM, TO, 0);
        EcPrice maximum = new EcPrice(priceId, ecProductId, skuId, MAX, PriceType.EXCLUSIVE, FROM, TO, MAX);

        // Then
        Assertions.assertThat(zero.amount()).isZero();
        Assertions.assertThat(zero.version()).isZero();
        Assertions.assertThat(maximum.amount()).isEqualTo(MAX);
        Assertions.assertThat(maximum.version()).isEqualTo(MAX);
        Assertions.assertThat(maximum.priceType()).isEqualTo(PriceType.EXCLUSIVE);
    }

    @Test
    @DisplayName("適用期間は開始時刻を含み、終了時刻を含まない")
    void evaluatesHalfOpenPeriod() {
        // Given
        EcPrice ecPrice = new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, FROM, TO, 0);

        // When
        // Then
        Assertions.assertThat(ecPrice.isEffectiveAt(FROM.minusNanos(1000))).isFalse();
        Assertions.assertThat(ecPrice.isEffectiveAt(FROM)).isTrue();
        Assertions.assertThat(ecPrice.isEffectiveAt(TO.minusNanos(1000))).isTrue();
        Assertions.assertThat(ecPrice.isEffectiveAt(TO)).isFalse();
        Assertions.assertThat(ecPrice.isEffectiveAt(TO.plusNanos(1000))).isFalse();
    }

    @Test
    @DisplayName("終了時刻未設定の価格版は開始以後に有効であり、期限を補わない")
    void evaluatesOpenPeriod() {
        // Given
        EcPrice ecPrice = new EcPrice(priceId, ecProductId, skuId, 100, PriceType.EXCLUSIVE, FROM, null, 0);

        // When
        // Then
        Assertions.assertThat(ecPrice.effectiveTo()).isNull();
        Assertions.assertThat(ecPrice.isEffectiveAt(FROM.minusNanos(1000))).isFalse();
        Assertions.assertThat(ecPrice.isEffectiveAt(FROM)).isTrue();
        Assertions.assertThat(ecPrice.isEffectiveAt(TO.plusSeconds(86400))).isTrue();
        Assertions.assertThatNullPointerException().isThrownBy(() -> ecPrice.isEffectiveAt(null));
    }

    @Test
    @DisplayName("必須属性の欠損、負数・安全整数超過、空または逆転期間を直接生成時にも拒否する")
    void rejectsInvalidPrice() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(null, ecProductId, skuId, 100, PriceType.INCLUSIVE, FROM, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, null, skuId, 100, PriceType.INCLUSIVE, FROM, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, null, 100, PriceType.INCLUSIVE, FROM, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, -1, PriceType.INCLUSIVE, FROM, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, MAX + 1, PriceType.INCLUSIVE, FROM, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, 100, null, FROM, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, null, TO, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, FROM, FROM, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, TO, FROM, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, FROM, TO, -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, FROM, TO, MAX + 1));
    }

    @Test
    @DisplayName("内税価格は通常配送の税率が変わっても保存済み税込額を維持する")
    void retainsInclusiveReferenceAmount() {
        // Given
        EcPrice ecPrice = new EcPrice(priceId, ecProductId, skuId, 1080, PriceType.INCLUSIVE, FROM, TO, 0);

        // When
        // Then
        Assertions.assertThat(ecPrice.unroundedReferenceTaxIncludedYen(800)).isEqualByComparingTo("1080");
        Assertions.assertThat(ecPrice.unroundedReferenceTaxIncludedYen(100)).isEqualByComparingTo("1080");
        Assertions.assertThat(ecPrice.amount()).isEqualTo(1080);
    }

    @Test
    @DisplayName("外税価格は税抜額を維持して通常配送税率を正確に加算する")
    void calculatesExclusiveReferenceAmount() {
        // Given
        EcPrice ecPrice = new EcPrice(priceId, ecProductId, skuId, 1000, PriceType.EXCLUSIVE, FROM, TO, 0);

        // When
        // Then
        Assertions.assertThat(ecPrice.unroundedReferenceTaxIncludedYen(800)).isEqualByComparingTo("1080");
        Assertions.assertThat(ecPrice.unroundedReferenceTaxIncludedYen(100)).isEqualByComparingTo("1010");
        Assertions.assertThat(ecPrice.amount()).isEqualTo(1000);
    }

    @Test
    @DisplayName("参考計算の外税端数を勝手に丸めず、税率ゼロと最大税率でも正確な中間値を保持する")
    void retainsExactUnroundedAmount() {
        // Given
        EcPrice fractional = new EcPrice(priceId, ecProductId, skuId, 101, PriceType.EXCLUSIVE, FROM, TO, 0);
        EcPrice maximum = new EcPrice(priceId, ecProductId, skuId, MAX, PriceType.EXCLUSIVE, FROM, TO, 0);
        EcPrice free = new EcPrice(priceId, ecProductId, skuId, 0, PriceType.EXCLUSIVE, FROM, TO, 0);

        // When
        // Then
        Assertions.assertThat(fractional.unroundedReferenceTaxIncludedYen(800)).isEqualByComparingTo("109.08");
        Assertions.assertThat(fractional.unroundedReferenceTaxIncludedYen(0)).isEqualByComparingTo("101");
        Assertions.assertThat(maximum.unroundedReferenceTaxIncludedYen(10000))
                .isEqualByComparingTo("18014398509481982");
        Assertions.assertThat(free.unroundedReferenceTaxIncludedYen(10000)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("通常配送の採用税率が許容範囲外なら内税・外税とも計算を拒否する")
    void rejectsInvalidReferenceTaxRate() {
        // Given
        EcPrice inclusive = new EcPrice(priceId, ecProductId, skuId, 100, PriceType.INCLUSIVE, FROM, TO, 0);
        EcPrice exclusive = new EcPrice(priceId, ecProductId, skuId, 100, PriceType.EXCLUSIVE, FROM, TO, 0);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                inclusive.unroundedReferenceTaxIncludedYen(-1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                inclusive.unroundedReferenceTaxIncludedYen(10001));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                exclusive.unroundedReferenceTaxIncludedYen(-1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                exclusive.unroundedReferenceTaxIncludedYen(10001));
    }
}
