package com.netakiryosuke.inventory.configuration;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.mock.env.MockEnvironment;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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

    // 隔離Keycloak 26.8.4 に、通常m2m Realmと別鍵のinventory-fixture-alt Realmを構成する。
    // 両Realmのec-inventoryはClient Credentials専用とし、同一audience/scopeを発行する。
    // 通常Realmのテスト用clientのみaccess token寿命を15秒以下に設定してから実行する。
    @Test
    @EnabledIfEnvironmentVariable(named = "INVENTORY_KEYCLOAK_BOUNDARY_FIXTURE", matches = "true")
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("隔離した別Realmの正規実発行tokenを在庫M2M境界が拒否する")
    void rejectsValidOtherRealmToken() throws Exception {
        // Given
        String issuer = fixtureIssuer();
        String alternateIssuer = URI.create(issuer).resolve("/realms/inventory-fixture-alt").toString();
        HttpClient client = fixtureHttpClient();
        String alternateToken = freshFixtureToken(client, alternateIssuer,
                "INVENTORY_KEYCLOAK_FIXTURE_OTHER_REALM_CLIENT_SECRET");
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(3));
        NimbusJwtDecoder alternateDecoder = NimbusJwtDecoder
                .withJwkSetUri(alternateIssuer + "/protocol/openid-connect/certs")
                .jwsAlgorithm(SignatureAlgorithm.RS256).restOperations(new RestTemplate(factory)).build();
        alternateDecoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(alternateIssuer));
        InventoryM2mJwtDecoder decoder = new InventoryM2mJwtDecoder(new InventoryM2mTokenPolicy(
                environment(issuer, fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_SUBJECT")), Clock.systemUTC()));
        String normalToken = freshFixtureToken(client, issuer, "INVENTORY_KEYCLOAK_FIXTURE_SHORT_LIVED_CLIENT_SECRET");
        // When
        Jwt verifiedAlternate = alternateDecoder.decode(alternateToken);
        Jwt verifiedNormal = decoder.decode(normalToken);
        // Then
        Assertions.assertThat(verifiedAlternate.getAudience()).containsExactly("inventory-api");
        Assertions.assertThat(verifiedAlternate.getClaimAsString("azp")).isEqualTo("ec-inventory");
        Assertions.assertThat(verifiedAlternate.getClaimAsString("typ")).isEqualTo("Bearer");
        Assertions.assertThat(verifiedAlternate.getClaimAsString("scope")).isEqualTo("ec.inventory.read");
        Assertions.assertThat(verifiedNormal.getAudience()).containsExactly("inventory-api");
        Assertions.assertThat(verifiedAlternate.getExpiresAt()).isAfter(Instant.now());
        Assertions.assertThatThrownBy(() -> decoder.decode(alternateToken))
                .isInstanceOf(BadJwtException.class).hasMessage("Invalid inventory M2M access token").hasNoCause();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "INVENTORY_KEYCLOAK_BOUNDARY_FIXTURE", matches = "true")
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("実発行された短寿命tokenを実時間経過前は受理し期限到達後に拒否する")
    void rejectsPreviouslyAcceptedTokenAfterRealExpiry() throws Exception {
        // Given
        String issuer = fixtureIssuer();
        String subject = fixtureValue("INVENTORY_KEYCLOAK_FIXTURE_SUBJECT");
        InventoryM2mJwtDecoder decoder = new InventoryM2mJwtDecoder(new InventoryM2mTokenPolicy(
                environment(issuer, subject), Clock.systemUTC()));
        String token = freshFixtureToken(fixtureHttpClient(), issuer,
                "INVENTORY_KEYCLOAK_FIXTURE_SHORT_LIVED_CLIENT_SECRET");
        // When
        Jwt verified = decoder.decode(token);
        Instant expiresAt = verified.getExpiresAt();
        // Then
        Assertions.assertThat(verified.getSubject()).isEqualTo(subject);
        Assertions.assertThat(Duration.between(verified.getIssuedAt(), expiresAt).toMillis())
                .isBetween(1L, 15_000L);
        Duration remaining = Duration.between(Instant.now(), expiresAt);
        Assertions.assertThat(remaining.toNanos()).isBetween(1L, Duration.ofSeconds(15).toNanos());
        Thread.sleep(remaining.plusMillis(100));
        Assertions.assertThat(Instant.now()).isAfterOrEqualTo(expiresAt);
        Assertions.assertThatThrownBy(() -> decoder.decode(token))
                .isInstanceOf(BadJwtException.class).hasMessage("Invalid inventory M2M access token").hasNoCause();
    }

    private static HttpClient fixtureHttpClient() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3)).build();
    }

    private static String freshFixtureToken(HttpClient client, String issuer, String secretVariable) throws Exception {
        String form = "grant_type=client_credentials&client_id=ec-inventory&client_secret="
                + URLEncoder.encode(fixtureValue(secretVariable), StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(issuer + "/protocol/openid-connect/token"))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        Assertions.assertThat(response.statusCode()).isEqualTo(200);
        try {
            JsonNode token = JsonMapper.builder().build().readTree(response.body()).path("access_token");
            if (token.isTextual() && !token.asText().isBlank()) {
                return token.asText();
            }
        } catch (RuntimeException exception) {
            Assertions.fail("Isolated Keycloak token JSON is invalid");
        }
        throw new IllegalArgumentException("Isolated Keycloak token response is invalid");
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
