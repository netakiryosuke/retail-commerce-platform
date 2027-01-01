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
}
