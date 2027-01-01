package com.netakiryosuke.mockpsp.configuration;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PspRawClaimsTest {
    private static final long NOW = Instant.parse("2027-01-01T00:00:00Z").getEpochSecond();

    @Test
    @DisplayName("正しい文字列と整数秒、audienceの標準表現、nbf省略を受け付ける")
    void acceptsValidShapes() {
        // Given
        Map<String, Object> stringAudience = valid();
        Map<String, Object> arrayAudience = valid();
        arrayAudience.put("aud", List.of("psp-api"));
        arrayAudience.put("nbf", NOW);
        // When
        boolean stringValid = PspRawClaims.valid(stringAudience);
        boolean arrayValid = PspRawClaims.valid(arrayAudience);
        // Then
        Assertions.assertThat(stringValid).isTrue();
        Assertions.assertThat(arrayValid).isTrue();
    }

    @Test
    @DisplayName("文字列でない必須claimや不正なaudienceを拒否する")
    void rejectsWrongTypes() {
        // Given
        Map<String, Object> numericSubject = valid();
        numericSubject.put("sub", 42);
        Map<String, Object> missingSubject = valid();
        missingSubject.remove("sub");
        Map<String, Object> invalidAudience = valid();
        invalidAudience.put("aud", List.of(42));
        Map<String, Object> invalidScope = valid();
        invalidScope.put("scope", List.of("psp.authorization.read"));
        // When
        List<Boolean> validShapes = List.of(PspRawClaims.valid(numericSubject),
                PspRawClaims.valid(missingSubject), PspRawClaims.valid(invalidAudience),
                PspRawClaims.valid(invalidScope));
        // Then
        Assertions.assertThat(validShapes).containsOnly(false);
    }

    @Test
    @DisplayName("省略可能な日時も存在する場合は整数秒と安全な範囲を要求する")
    void rejectsInvalidDateShapes() {
        // Given
        Map<String, Object> missing = valid();
        missing.remove("exp");
        Map<String, Object> nullNotBefore = valid();
        nullNotBefore.put("nbf", null);
        Map<String, Object> fractional = valid();
        fractional.put("iat", 1.5);
        Map<String, Object> outOfRange = valid();
        outOfRange.put("exp", Long.MAX_VALUE);
        // When
        List<Boolean> validShapes = List.of(PspRawClaims.valid(missing),
                PspRawClaims.valid(nullNotBefore), PspRawClaims.valid(fractional),
                PspRawClaims.valid(outOfRange));
        // Then
        Assertions.assertThat(validShapes).containsOnly(false);
    }

    private static Map<String, Object> valid() {
        return new HashMap<>(Map.of("iss", "https://example.invalid/realms/m2m",
                "sub", "fixture-sub", "azp", "ec-psp", "typ", "Bearer", "aud", "psp-api",
                "scope", "psp.authorization.read", "iat", NOW, "exp", NOW + 299));
    }
}
