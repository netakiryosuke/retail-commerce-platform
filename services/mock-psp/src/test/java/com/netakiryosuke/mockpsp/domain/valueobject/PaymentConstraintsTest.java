package com.netakiryosuke.mockpsp.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentConstraintsTest {
    @Test
    @DisplayName("正額JPY整数円の最小・最大と上限超過を検証する")
    void validatesMoneyBounds() {
        // Given
        long maximum = 9007199254740991L;
        // When
        Money minimumMoney = new Money(1, Money.Currency.JPY);
        Money maximumMoney = new Money(maximum, Money.Currency.JPY);
        // Then
        Assertions.assertThat(minimumMoney.amount()).isEqualTo(1);
        Assertions.assertThat(maximumMoney.amount()).isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> new Money(0, Money.Currency.JPY)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Money(maximum + 1, Money.Currency.JPY))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Money(1, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("opaque token・冪等キーはUnicodeコードポイント上限を適用し、生値を文字列化しない")
    void validatesOpaqueInputBounds() {
        // Given
        String supplementary = "🛍";
        // When
        IdempotencyKey key = new IdempotencyKey(supplementary.repeat(128));
        MockVerificationToken token = new MockVerificationToken(supplementary.repeat(128));
        // Then
        Assertions.assertThat(key.value()).isEqualTo(supplementary.repeat(128));
        Assertions.assertThat(token.value()).isEqualTo(supplementary.repeat(128));
        Assertions.assertThat(key.toString()).doesNotContain(supplementary);
        Assertions.assertThat(token.toString()).doesNotContain(supplementary);
        Assertions.assertThatThrownBy(() -> new IdempotencyKey("a".repeat(15))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new IdempotencyKey(supplementary.repeat(129)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new MockVerificationToken("")).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new MockVerificationToken(supplementary.repeat(129)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("UnicodeのNUL・孤立サロゲートと不正な内部ダイジェストを拒否する")
    void rejectsMalformedValues() {
        // Given
        String nullCharacter = "\0";
        String loneHighSurrogate = "\uD800";
        String loneLowSurrogate = "\uDC00";
        // When
        Throwable nullCharacterFailure = Assertions.catchThrowable(() -> new MockVerificationToken(nullCharacter));
        Throwable highSurrogateFailure = Assertions.catchThrowable(() -> new MockVerificationToken(loneHighSurrogate));
        Throwable lowSurrogateFailure = Assertions.catchThrowable(() -> new MockVerificationToken(loneLowSurrogate));
        Throwable uppercaseDigestFailure = Assertions.catchThrowable(() -> new OperationDigest("A".repeat(64)));
        Throwable shortDigestFailure = Assertions.catchThrowable(() -> new OperationDigest("a".repeat(63)));
        // Then
        Assertions.assertThat(nullCharacterFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(highSurrogateFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(lowSurrogateFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(uppercaseDigestFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(shortDigestFailure).isInstanceOf(IllegalArgumentException.class);
    }
}
