package com.netakiryosuke.mockpsp.configuration;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringJUnitWebConfig(PspSecurityConfigurationTest.TestConfiguration.class)
@TestPropertySource(properties = "psp.security.enabled=false")
class PspSecurityConfigurationTest {
    @Autowired
    private WebApplicationContext context;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    private MockMvcTester mvc;

    @BeforeEach
    void prepare() {
        mvc = MockMvcTester.create(MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain).build());
    }

    @Test
    @DisplayName("既定状態のHTTPはGETヘルスだけ許可し他のパス・メソッドを拒否")
    void exposesOnlyHealth() throws Exception {
        // Given
        String healthPath = "/actuator/health";
        // When
        MvcTestResult health = mvc.get().uri(healthPath).exchange();
        MvcTestResult postHealth = mvc.post().uri(healthPath).exchange();
        MvcTestResult info = mvc.get().uri("/actuator/info").exchange();
        MvcTestResult authorizations = mvc.get().uri("/authorizations").exchange();
        // Then
        Assertions.assertThat(health).hasStatusOk();
        assertProblem(postHealth, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        assertProblem(info, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        assertProblem(authorizations, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
    }

    @Test
    @DisplayName("無効化時はBearer付きリクエストを認証しない")
    void disabledAuthenticationRejectsBearer() throws Exception {
        // Given
        String bearer = "Bearer fixture-token";
        // When
        MvcTestResult result = mvc.get().uri("/authorizations/fixture-private-id?secret=fixture-private-query")
                .header("Authorization", bearer).exchange();
        MvcTestResult repeated = mvc.get().uri("/authorizations/fixture-private-id?secret=fixture-private-query")
                .header("Authorization", bearer).exchange();
        // Then
        String instance = assertProblem(result, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        String repeatedInstance = assertProblem(repeated, 401, "Unauthorized", "UNAUTHORIZED",
                "Authentication is required.");
        Assertions.assertThat(instance).isNotEqualTo(repeatedInstance);
        Assertions.assertThat(result.getResponse().getContentAsString()).doesNotContain(
                bearer, "fixture-token", "fixture-private-id", "fixture-private-query", "PSP authentication disabled");
    }

    @Test
    @DisplayName("実署名で認証済みでも公開前のパスは安全な403として拒否する")
    void deniesAuthenticatedRequest() throws Exception {
        // Given
        String issuer = "https://example.invalid/realms/m2m";
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair trusted = generator.generateKeyPair();
        String token = signedToken(trusted, issuer);
        String invalidToken = signedToken(generator.generateKeyPair(), issuer);
        // When
        SecurityResponses responses = requestWithVerifiedToken(trusted, issuer, token, invalidToken);
        // Then
        MvcTestResult denied = responses.denied();
        String instance = assertProblem(denied, 403, "Forbidden", "FORBIDDEN", "The requested operation is not permitted.");
        String repeatedInstance = assertProblem(responses.repeated(), 403, "Forbidden", "FORBIDDEN",
                "The requested operation is not permitted.");
        Assertions.assertThat(instance).isNotEqualTo(repeatedInstance);
        assertProblem(responses.invalid(), 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        Assertions.assertThat(responses.invalid().getResponse().getContentAsString()).doesNotContain(invalidToken,
                "fixture-private-id", "fixture-private-query", "fixture-sub", "fixture-merchant", issuer,
                "JWT", "signature", "BadJwtException");
        Assertions.assertThat(denied.getResponse().getHeader("WWW-Authenticate")).isNull();
        Assertions.assertThat(denied.getResponse().getContentAsString()).doesNotContain(token,
                "fixture-private-id", "fixture-private-query", "fixture-sub", "fixture-merchant", issuer);
    }

    private record SecurityResponses(MvcTestResult denied, MvcTestResult repeated, MvcTestResult invalid) {}

    private static SecurityResponses requestWithVerifiedToken(KeyPair trusted, String issuer, String token,
            String invalidToken) throws Exception {
        String keySet = new JWKSet(new RSAKey.Builder((RSAPublicKey) trusted.getPublic()).keyID("first").build()).toString();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            byte[] bytes = keySet.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try (AnnotationConfigWebApplicationContext enabled = new AnnotationConfigWebApplicationContext()) {
            enabled.setServletContext(new MockServletContext());
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(enabled, "psp.security.enabled=true",
                    "psp.security.issuer=" + issuer,
                    "psp.security.jwk-set-uri=http://127.0.0.1:" + server.getAddress().getPort() + "/jwks",
                    "psp.security.subject=fixture-sub", "psp.security.merchant-id=fixture-merchant");
            enabled.register(TestConfiguration.class);
            enabled.refresh();
            MockMvcTester tester = MockMvcTester.create(MockMvcBuilders.webAppContextSetup(enabled)
                    .addFilters(enabled.getBean(FilterChainProxy.class)).build());
            MvcTestResult denied = request(tester, token);
            MvcTestResult repeated = request(tester, token);
            MvcTestResult invalid = request(tester, invalidToken);
            return new SecurityResponses(denied, repeated, invalid);
        } finally {
            server.stop(0);
        }
    }

    private static MvcTestResult request(MockMvcTester tester, String token) throws Exception {
        return tester.get().uri("/authorizations/fixture-private-id?secret=fixture-private-query")
                .header("Authorization", "Bearer " + token).exchange();
    }

    private static String signedToken(KeyPair keyPair, String issuer) throws Exception {
        Instant now = Clock.systemUTC().instant();
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject("fixture-sub")
                .audience("psp-api").claim("azp", "ec-psp").claim("typ", "Bearer")
                .claim("scope", "psp.authorization.read").issueTime(Date.from(now.minusSeconds(1)))
                .expirationTime(Date.from(now.plusSeconds(299))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID("first").build(), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return jwt.serialize();
    }

    private static String assertProblem(MvcTestResult result, int status, String title, String code, String detail)
            throws Exception {
        Assertions.assertThat(result).hasStatus(status).hasHeader("Cache-Control", "no-store");
        MediaType contentType = MediaType.parseMediaType(result.getResponse().getContentType());
        Assertions.assertThat(contentType.getType()).isEqualTo("application");
        Assertions.assertThat(contentType.getSubtype()).isEqualTo("problem+json");
        if (status == 401) {
            Assertions.assertThat(result).hasHeader("WWW-Authenticate", "Bearer");
        }
        Map<String, Object> body = JSONObjectUtils.parse(result.getResponse().getContentAsString());
        Assertions.assertThat(body).containsOnlyKeys("type", "title", "status", "detail", "instance", "code", "correlationId")
                .containsEntry("type", "about:blank").containsEntry("title", title)
                .containsEntry("detail", detail).containsEntry("code", code);
        Assertions.assertThat(body.get("status")).isInstanceOfAny(Integer.class, Long.class);
        Assertions.assertThat(((Number) body.get("status")).longValue()).isEqualTo(result.getResponse().getStatus());
        Assertions.assertThat(body.get("instance")).isInstanceOf(String.class);
        String instance = (String) body.get("instance");
        Assertions.assertThat(instance).matches("urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
        Assertions.assertThat(body.get("correlationId")).isInstanceOf(String.class);
        Assertions.assertThat((String) body.get("correlationId")).isNotBlank();
        Assertions.assertThat(instance).isNotEqualTo("urn:uuid:" + body.get("correlationId"));
        return instance;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(PspSecurityConfiguration.class)
    static class TestConfiguration {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        HealthFixture healthFixture() {
            return new HealthFixture();
        }
    }

    @RestController
    static class HealthFixture {
        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }
    }
}
