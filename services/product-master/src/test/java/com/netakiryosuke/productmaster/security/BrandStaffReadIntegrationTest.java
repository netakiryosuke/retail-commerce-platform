package com.netakiryosuke.productmaster.security;

import com.netakiryosuke.productmaster.application.port.StaffTokenIntrospection;
import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "server.address=127.0.0.1"})
@Import(BrandStaffReadIntegrationTest.WebConfiguration.class)
class BrandStaffReadIntegrationTest {
    private static final URI ISSUER = URI.create("https://staff-fixture.invalid/realms/staff");
    private static final UUID BRAND_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    @LocalServerPort
    private int port;
    @Autowired
    private RSAKey key;
    @Autowired
    private AtomicBoolean active;
    @MockitoBean
    private DataSource dataSource;
    @MockitoBean
    private BrandRepository repository;
    @MockitoBean
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        active.set(true);
        Mockito.when(transactionManager.getTransaction(Mockito.any())).thenAnswer(invocation -> new SimpleTransactionStatus());
    }

    @Test
    @DisplayName("署名済MFAかつ現在roleのある職員だけが検索・照会を行いDomainを返す")
    void readsBrandThroughHttp() throws Exception {
        // Given
        Brand brand = new Brand(BRAND_ID, "BR01", "ブランド", MasterStatus.ACTIVE, 4, Instant.EPOCH);
        PageRequest pageable = PageRequest.of(0, 20);
        Mockito.when(repository.findByCodeAndNameContainingAndStatus("BR01", null, null, pageable))
                .thenReturn(new PageImpl<>(List.of(brand), pageable, 1));
        Mockito.when(repository.findById(BRAND_ID)).thenReturn(Optional.of(brand));
        String token = token(Map.of());

        // When
        HttpResponse<String> search = get("/brands?code=BR01", token);
        HttpResponse<String> lookup = get("/brands/" + BRAND_ID, token);

        // Then
        Assertions.assertThat(search.statusCode()).isEqualTo(200);
        JsonNode page = json(search);
        Assertions.assertThat(page.size()).isEqualTo(5);
        Assertions.assertThat(page.path("page").asInt()).isZero();
        Assertions.assertThat(page.path("size").asInt()).isEqualTo(20);
        Assertions.assertThat(page.path("totalElements").asInt()).isEqualTo(1);
        Assertions.assertThat(page.path("totalPages").asInt()).isEqualTo(1);
        Assertions.assertThat(page.path("content").get(0)).isEqualTo(json(lookup));
        Assertions.assertThat(json(lookup).size()).isEqualTo(6);
        Assertions.assertThat(json(lookup).path("id").asText()).isEqualTo(BRAND_ID.toString());
        Assertions.assertThat(lookup.headers().firstValue(HttpHeaders.ETAG).orElseThrow()).isEqualTo("\"4\"");
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(Mockito.any());
        Mockito.verify(repository).findById(BRAND_ID);
    }

    @Test
    @DisplayName("誤用途・MFA不成立・現在権限剥奪を拒否し業務TXとRepositoryを呼ばない")
    void rejectsBeforeBusinessTransaction() throws Exception {
        // Given
        String valid = token(Map.of());

        // When
        HttpResponse<String> noToken = get("/brands", null);
        HttpResponse<String> wrongIssuer = get("/brands", token(Map.of("iss", "https://staff-fixture.invalid/realms/m2m")));
        HttpResponse<String> wrongRole = get("/brands", token(Map.of("resource_access", resources("product.cost.read"))));
        HttpResponse<String> noMfa = get("/brands", token(Map.of("amr", List.of("pwd"))));
        active.set(false);
        HttpResponse<String> revoked = get("/brands/" + BRAND_ID, valid);
        HttpResponse<String> wrongMethod = send("/brands", valid, "POST");

        // Then
        Assertions.assertThat(noToken.statusCode()).isEqualTo(401);
        Assertions.assertThat(wrongIssuer.statusCode()).isEqualTo(401);
        for (HttpResponse<String> denied : List.of(wrongRole, noMfa, revoked)) {
            Assertions.assertThat(denied.statusCode()).isEqualTo(403);
            Assertions.assertThat(json(denied).path("code").asText()).isEqualTo("FORBIDDEN");
            Assertions.assertThat(denied.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow()).startsWith("application/problem+json");
        }
        Assertions.assertThat(wrongMethod.statusCode()).isEqualTo(401);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("変更roleを持つ職員にも未実装の変更HTTPを公開せずブランド閲覧roleも代用しない")
    void rejectsWriteOnlyTokensAtHttpBoundary() throws Exception {
        // Given
        String write = token(Map.of("resource_access", resources("product.brand.write")));

        // When
        HttpResponse<String> read = get("/brands", write);
        HttpResponse<String> create = send("/brands", write, "POST");
        HttpResponse<String> update = send("/brands/" + BRAND_ID, write, "PATCH");
        HttpResponse<String> retire = send("/brands/" + BRAND_ID, write, "DELETE");

        // Then
        assertProblem(read, 403);
        for (HttpResponse<String> denied : List.of(create, update, retire)) {
            assertProblem(denied, 401);
        }
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("検索条件の形式・範囲とDB障害は区別し、検索CcはそのままRepositoryに渡す")
    void validatesSearchAndErrors() throws Exception {
        // Given
        String accessToken = token(Map.of());
        PageRequest pageable = PageRequest.of(0, 20);
        Mockito.when(repository.findByCodeAndNameContainingAndStatus(null, "\t", null, pageable))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));
        Mockito.when(repository.findById(BRAND_ID)).thenReturn(Optional.empty())
                .thenThrow(new DataAccessResourceFailureException("fixture-sensitive-value"));

        // When
        HttpResponse<String> emptyPage = get("/brands?page=", accessToken);
        HttpResponse<String> emptySize = get("/brands?size=", accessToken);
        HttpResponse<String> emptyStatus = get("/brands?status=", accessToken);
        HttpResponse<String> invalidLength = get("/brands?name=", accessToken);
        HttpResponse<String> invalidSize = get("/brands?size=101", accessToken);
        HttpResponse<String> invalidEncoding = get("/brands?name=%00", accessToken);
        HttpResponse<String> literal = get("/brands?name=%09", accessToken);
        HttpResponse<String> missing = get("/brands/" + BRAND_ID, accessToken);
        HttpResponse<String> unavailable = get("/brands/" + BRAND_ID, accessToken);
        HttpResponse<String> unauthenticated = get("/brands", null);

        // Then
        for (HttpResponse<String> malformed : List.of(emptyPage, emptySize, emptyStatus, invalidEncoding)) {
            assertProblem(malformed, 400);
        }
        assertProblem(invalidLength, 422);
        assertProblem(invalidSize, 422);
        assertProblem(missing, 404);
        assertProblem(unavailable, 503);
        assertProblem(unauthenticated, 401);
        Assertions.assertThat(unauthenticated.headers().firstValue(HttpHeaders.WWW_AUTHENTICATE)).contains("Bearer");
        Assertions.assertThat(literal.statusCode()).isEqualTo(200);
        Mockito.verify(repository).findByCodeAndNameContainingAndStatus(null, "\t", null, pageable);
    }

    private void assertProblem(HttpResponse<String> response, int status) throws Exception {
        Assertions.assertThat(response.statusCode()).isEqualTo(status);
        Assertions.assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow())
                .startsWith("application/problem+json");
        Assertions.assertThat(response.headers().firstValue(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        JsonNode body = json(response);
        Assertions.assertThat(body.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(body.path("type").asText()).isEqualTo("about:blank");
        Assertions.assertThat(body.path("title").asText()).isNotBlank();
        Assertions.assertThat(body.path("detail").asText()).isNotBlank();
        Assertions.assertThat(UUID.fromString(body.path("instance").asText().substring("urn:uuid:".length())).version()).isEqualTo(4);
        Assertions.assertThat(response.body()).doesNotContain("fixture-sensitive-value");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return send(path, token, "GET");
    }

    private HttpResponse<String> send(String path, String token, String method) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private JsonNode json(HttpResponse<String> result) throws Exception {
        return JsonMapper.builder().build().readTree(result.body());
    }

    private static Map<String, Object> resources(String role) {
        return Map.of("product-api", Map.of("roles", List.of(role)));
    }

    private String token(Map<String, Object> overrides) throws Exception {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new HashMap<>(Map.ofEntries(Map.entry("iss", ISSUER.toASCIIString()),
                Map.entry("sub", "fixture-subject"), Map.entry("azp", "admin"), Map.entry("aud", "product-api"),
                Map.entry("typ", "Bearer"), Map.entry("resource_access", resources("product.brand.read")),
                Map.entry("iat", now - 1), Map.entry("exp", now + 240), Map.entry("auth_time", now - 60),
                Map.entry("acr", "2"), Map.entry("amr", List.of("pwd", "otp"))));
        claims.putAll(overrides);
        JWSObject signed = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                new Payload(JsonMapper.builder().build().writeValueAsString(claims)));
        signed.sign(new RSASSASigner(key));
        return signed.serialize();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class WebConfiguration {
        @Bean
        RSAKey fixtureKey() throws Exception {
            return new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        }

        @Bean
        StaffProductJwtDecoder staffDecoder(RSAKey fixtureKey) throws Exception {
            NimbusJwtDecoder nimbus = NimbusJwtDecoder.withPublicKey(fixtureKey.toRSAPublicKey())
                    .signatureAlgorithm(SignatureAlgorithm.RS256).build();
            return new StaffProductJwtDecoder(nimbus, ISSUER, Clock.systemUTC());
        }

        @Bean
        StaffProductCurrentness currentness(StaffProductJwtDecoder staffDecoder) {
            return new StaffProductCurrentness(staffDecoder, ISSUER);
        }

        @Bean
        AtomicBoolean active() {
            return new AtomicBoolean(true);
        }

        @Bean
        StaffTokenIntrospection introspection(AtomicBoolean active) {
            return token -> Map.of("active", active.get(), "sub", "fixture-subject",
                    "azp", "admin", "aud", List.of("product-api"),
                    "resource_access", resources("product.brand.read"));
        }

    }
}
