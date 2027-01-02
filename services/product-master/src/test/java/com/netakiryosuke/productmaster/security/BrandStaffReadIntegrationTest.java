package com.netakiryosuke.productmaster.security;

import com.netakiryosuke.productmaster.application.port.StaffTokenIntrospection;
import com.netakiryosuke.productmaster.application.service.BrandApplicationService;
import com.netakiryosuke.productmaster.configuration.SecurityConfiguration;
import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.presentation.BrandControllerAdvice;
import com.netakiryosuke.productmaster.presentation.BrandRestController;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import jakarta.servlet.Filter;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BrandStaffReadIntegrationTest {
    private static final URI ISSUER = URI.create("https://staff-fixture.invalid/realms/staff");
    private static final UUID BRAND_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private final AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
    private RSAKey key;
    private MockMvcTester mvc;
    private BrandRepository repository;
    private PlatformTransactionManager transactionManager;
    private AtomicBoolean active;

    @BeforeEach
    void setUp() throws Exception {
        context.setServletContext(new MockServletContext());
        context.register(WebConfiguration.class, SecurityConfiguration.class, BrandRestController.class,
                BrandControllerAdvice.class, BrandApplicationService.class, StaffProductMethodAuthorization.class);
        context.refresh();
        key = context.getBean(RSAKey.class);
        mvc = MockMvcTester.from(context, builder ->
                builder.addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build());
        repository = context.getBean(BrandRepository.class);
        transactionManager = context.getBean(PlatformTransactionManager.class);
        active = context.getBean(AtomicBoolean.class);
    }

    @AfterEach
    void closeContext() {
        context.close();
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
        MvcTestResult search = get("/brands?code=BR01", token);
        MvcTestResult lookup = get("/brands/" + BRAND_ID, token);

        // Then
        Assertions.assertThat(search.getResponse().getStatus()).isEqualTo(200);
        JsonNode page = json(search);
        Assertions.assertThat(page.size()).isEqualTo(5);
        Assertions.assertThat(page.path("page").asInt()).isZero();
        Assertions.assertThat(page.path("size").asInt()).isEqualTo(20);
        Assertions.assertThat(page.path("totalElements").asInt()).isEqualTo(1);
        Assertions.assertThat(page.path("totalPages").asInt()).isEqualTo(1);
        Assertions.assertThat(page.path("content").get(0)).isEqualTo(json(lookup));
        Assertions.assertThat(json(lookup).size()).isEqualTo(6);
        Assertions.assertThat(json(lookup).path("id").asText()).isEqualTo(BRAND_ID.toString());
        Assertions.assertThat(lookup.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo("\"4\"");
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(Mockito.any());
        Mockito.verify(repository).findById(BRAND_ID);
    }

    @Test
    @DisplayName("誤用途・MFA不成立・現在権限剥奪を拒否し業務TXとRepositoryを呼ばない")
    void rejectsBeforeBusinessTransaction() throws Exception {
        // Given
        String valid = token(Map.of());

        // When
        MvcTestResult noToken = mvc.get().uri("/brands").exchange();
        MvcTestResult wrongIssuer = get("/brands", token(Map.of("iss", "https://staff-fixture.invalid/realms/m2m")));
        MvcTestResult wrongRole = get("/brands", token(Map.of("resource_access", resources("product.cost.read"))));
        MvcTestResult noMfa = get("/brands", token(Map.of("amr", List.of("pwd"))));
        active.set(false);
        MvcTestResult revoked = get("/brands/" + BRAND_ID, valid);
        MvcTestResult wrongMethod = mvc.post().uri("/brands").header(HttpHeaders.AUTHORIZATION, "Bearer " + valid).exchange();

        // Then
        Assertions.assertThat(noToken.getResponse().getStatus()).isEqualTo(401);
        Assertions.assertThat(wrongIssuer.getResponse().getStatus()).isEqualTo(401);
        for (MvcTestResult denied : List.of(wrongRole, noMfa, revoked)) {
            Assertions.assertThat(denied.getResponse().getStatus()).isEqualTo(403);
            Assertions.assertThat(json(denied).path("code").asText()).isEqualTo("FORBIDDEN");
            Assertions.assertThat(denied.getResponse().getContentType()).startsWith("application/problem+json");
        }
        Assertions.assertThat(wrongMethod.getResponse().getStatus()).isEqualTo(401);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    private MvcTestResult get(String path, String token) {
        return mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
    }

    private JsonNode json(MvcTestResult result) throws Exception {
        return JsonMapper.builder().build().readTree(result.getResponse().getContentAsString());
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
    @EnableWebSecurity
    @EnableWebMvc
    @EnableTransactionManagement
    static class WebConfiguration {
        @Bean
        JsonMapper jsonMapper() {
            return (JsonMapper) new JacksonJsonHttpMessageConverter().getMapper();
        }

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

        @Bean
        BrandRepository brandRepository() {
            return Mockito.mock(BrandRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            PlatformTransactionManager manager = Mockito.mock(PlatformTransactionManager.class);
            Mockito.when(manager.getTransaction(Mockito.any())).thenAnswer(invocation -> new SimpleTransactionStatus());
            return manager;
        }
    }
}
