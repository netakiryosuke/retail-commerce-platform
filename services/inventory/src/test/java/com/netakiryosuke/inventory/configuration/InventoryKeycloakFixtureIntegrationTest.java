package com.netakiryosuke.inventory.configuration;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import org.springframework.mock.env.MockEnvironment;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

@EnabledIfEnvironmentVariable(named = "INVENTORY_KEYCLOAK_FIXTURE", matches = "true")
class InventoryKeycloakFixtureIntegrationTest {
    @Test
    @DisplayName("隔離Keycloakの通常Client Credentials tokenを実署名と固定JWKSで認証する")
    void acceptsNormalKeycloakFixtureToken() {
        // Given
        String issuer = fixtureIssuer();
        String subject = fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_SUBJECT");
        String token = fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_ACCESS_TOKEN");
        InventoryM2mTokenPolicy policy = new InventoryM2mTokenPolicy(environment(issuer, subject), Clock.systemUTC());
        InventoryM2mJwtDecoder decoder = new InventoryM2mJwtDecoder(policy);
        // When
        Jwt verified = decoder.decode(token);
        InventoryM2mAuthentication authentication = policy.authenticate(verified);
        // Then
        Assertions.assertThat(authentication.isAuthenticated()).isTrue();
        Assertions.assertThat(authentication.getAuthorities()).extracting("authority")
                .containsExactly("SCOPE_ec.inventory.read");
    }

    @Test
    @DisplayName("隔離Keycloakの別client・audience・scope tokenとallowlist失効後のtokenを拒否する")
    void rejectsOtherKeycloakFixtureTokensAndRevokedSubject() {
        // Given
        String issuer = fixtureIssuer();
        InventoryM2mJwtDecoder decoder = new InventoryM2mJwtDecoder(new InventoryM2mTokenPolicy(
                environment(issuer, fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_SUBJECT")), Clock.systemUTC()));
        List<String> otherTokens = List.of(
                fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_OTHER_CLIENT_TOKEN"),
                fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_OTHER_AUDIENCE_TOKEN"),
                fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_OTHER_SCOPE_TOKEN"));
        InventoryM2mJwtDecoder revokedDecoder = new InventoryM2mJwtDecoder(
                new InventoryM2mTokenPolicy(environment(issuer, null), Clock.systemUTC()));
        // When・Then
        for (String token : otherTokens) {
            Assertions.assertThatExceptionOfType(BadJwtException.class).isThrownBy(() -> decoder.decode(token));
        }
        Assertions.assertThatExceptionOfType(BadJwtException.class).isThrownBy(() ->
                revokedDecoder.decode(fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_ACCESS_TOKEN")));
    }

    private static MockEnvironment environment(String issuer, String subject) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("inventory.security.ec-m2m.enabled", "true")
                .withProperty("inventory.security.ec-m2m.issuer", issuer);
        if (subject != null) {
            environment.withProperty("inventory.security.ec-m2m.subjects[0]", subject);
        }
        return environment;
    }

    private static String fixtureIssuer() {
        String issuer = fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_ISSUER");
        if (!issuer.matches("http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/realms/m2m")
                || URI.create(issuer).getPort() > 65535) {
            throw new IllegalArgumentException("Isolated Keycloak loopback issuer is required");
        }
        return issuer;
    }

    private static String fixtureValue(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Isolated Keycloak fixture values are required");
        }
        return value;
    }
}
