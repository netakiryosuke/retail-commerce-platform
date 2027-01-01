package com.netakiryosuke.productmaster.configuration;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import org.assertj.core.api.Assertions;

class CoreCostSecurityPropertiesTest {
    private static final String ISSUER = "https://private-fixture.example.invalid/realms/m2m";
    private static final String SUBJECT = "private-fixture-subject";

    @Test
    @DisplayName("専用設定を読み込み、JWKSのURIを固定し、機微な設定値を文字列表現に出さない")
    void bindsDedicatedProperties() {
        // Given
        MockEnvironment environment = new MockEnvironment()
                .withProperty("product.security.core-cost.issuer", ISSUER)
                .withProperty("product.security.core-cost.subjects[0]", SUBJECT);

        // When
        CoreCostSecurityProperties properties = CoreCostSecurityProperties.bind(environment);

        // Then
        Assertions.assertThat(properties.issuer()).isEqualTo(ISSUER);
        Assertions.assertThat(properties.subjects()).containsExactly(SUBJECT);
        Assertions.assertThat(properties.jwkSetUri().toString()).isEqualTo(ISSUER + "/protocol/openid-connect/certs");
        Assertions.assertThat(properties.toString()).doesNotContain(ISSUER, SUBJECT);
    }

    @Test
    @DisplayName("不正な設定値を例外や原因に出さない")
    void rejectsMalformedPropertiesWithoutExposingValues() {
        // Given
        MockEnvironment environment = new MockEnvironment()
                .withProperty("product.security.core-cost.issuer", ISSUER + "?secret=fixture-secret")
                .withProperty("product.security.core-cost.subjects[0]", SUBJECT);

        // When
        // Then
        Assertions.assertThatThrownBy(() -> CoreCostSecurityProperties.bind(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("M2M認証設定が不正です")
                .hasNoCause()
                .hasMessageNotContaining("fixture-secret");
    }

    @Test
    @DisplayName("空の許可リストは許可主体なしとして扱う")
    void emptyAllowlistMeansNoAllowedSubject() {
        // Given
        MockEnvironment environment = new MockEnvironment()
                .withProperty("product.security.core-cost.issuer", ISSUER);

        // When
        CoreCostSecurityProperties properties = CoreCostSecurityProperties.bind(environment);

        // Then
        Assertions.assertThat(properties.subjects()).isEmpty();
    }

    @Test
    @DisplayName("非ループバックHTTP、別Realm、空白主体を拒否する")
    void rejectsUnapprovedSettings() {
        // Given
        Set<String> subjects = Set.of(SUBJECT);

        // When
        // Then
        Assertions.assertThatThrownBy(() -> new CoreCostSecurityProperties("http://private-fixture.example.invalid/realms/m2m", subjects))
                .isInstanceOf(IllegalArgumentException.class).hasNoCause();
        Assertions.assertThatThrownBy(() -> new CoreCostSecurityProperties("https://private-fixture.example.invalid/realms/staff", subjects))
                .isInstanceOf(IllegalArgumentException.class).hasNoCause();
        Assertions.assertThatThrownBy(() -> new CoreCostSecurityProperties(ISSUER, Set.of(" ")))
                .isInstanceOf(IllegalArgumentException.class).hasNoCause();
    }
}
