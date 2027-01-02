package com.netakiryosuke.inventory.configuration;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.repository.InventoryRepository;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationRepository;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.flyway.enabled=false",
        "management.health.db.enabled=false",
        "inventory.security.ec-m2m.enabled=true",
        "inventory.security.ec-m2m.issuer=https://issuer.example/realms/m2m",
        "inventory.security.ec-m2m.subjects[0]=fixture-subject"
})
class InventoryAvailabilityHttpTest {
    private static final String PATH = "/inventory-availabilities";
    private static final String FIRST = "11111111-1111-4111-8111-111111111111";
    private static final String SECOND = "aaaaaaaa-2222-4222-8222-222222222222";
    private static final String AUTHORIZATION = "Bearer fixture-token";
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @MockitoBean
    private DataSource dataSource;

    @MockitoBean
    private InventoryM2mJwtDecoder decoder;

    @MockitoBean
    private InventoryRepository inventoryRepository;

    @MockitoBean
    private InventoryReservationRepository inventoryReservationRepository;

    @MockitoBean
    private PlatformTransactionManager transactionManager;

    private MockMvcTester mvc;

    @BeforeEach
    void prepare() {
        mvc = MockMvcTester.create(MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain).build());
        Mockito.when(decoder.decode("fixture-token"))
                .thenReturn(token("ec-inventory", "fixture-subject", "ec.inventory.read"));
        Mockito.when(transactionManager.getTransaction(Mockito.any())).thenReturn(Mockito.mock(TransactionStatus.class));
    }

    @Test
    @DisplayName("繰返しSKUを実ApplicationServiceに渡し、未登録0・共通評価時刻のDomain値だけを返す")
    void returnsDomainAvailability() throws Exception {
        // Given
        SkuId first = new SkuId(UUID.fromString(FIRST));
        SkuId second = new SkuId(UUID.fromString(SECOND));
        List<SkuId> skuIds = List.of(first, second);
        Instant updatedAt = Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.MICROS);
        Mockito.when(inventoryRepository.findByIds(skuIds)).thenReturn(List.of(new Inventory(first, 8, 0, updatedAt)));
        Mockito.when(inventoryReservationRepository.findBySkuIds(skuIds)).thenReturn(List.of());
        // When
        MvcTestResult result = mvc.get().uri(PATH + "?skuId=" + FIRST + "&skuId=" + SECOND)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        // Then
        Assertions.assertThat(result).hasStatusOk().hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        JsonNode json = JSON_MAPPER.readTree(result.getResponse().getContentAsString());
        Assertions.assertThat(json.isArray()).isTrue();
        Assertions.assertThat(json.size()).isEqualTo(2);
        Assertions.assertThat(json.get(0).size()).isEqualTo(3);
        Assertions.assertThat(json.get(1).size()).isEqualTo(3);
        Assertions.assertThat(json.get(0).path("skuId").isString()).isTrue();
        Assertions.assertThat(json.get(0).path("skuId").asText()).isEqualTo(FIRST);
        Assertions.assertThat(json.get(1).path("skuId").asText()).isEqualTo(SECOND);
        Assertions.assertThat(json.get(0).path("available").isIntegralNumber()).isTrue();
        Assertions.assertThat(json.get(0).path("available").asLong()).isEqualTo(8);
        Assertions.assertThat(json.get(1).path("available").asLong()).isZero();
        Instant evaluatedAt = Instant.parse(json.get(0).path("evaluatedAt").asText());
        Assertions.assertThat(evaluatedAt).isAfter(updatedAt);
        Assertions.assertThat(json.get(1).path("evaluatedAt").asText())
                .isEqualTo(json.get(0).path("evaluatedAt").asText());
        Mockito.verify(inventoryRepository).findByIds(skuIds);
        Mockito.verify(inventoryReservationRepository).findBySkuIds(skuIds);
    }

    @Test
    @DisplayName("100件の上限を許容し、全て未登録なら0を返す")
    void acceptsMaximumBatch() throws Exception {
        // Given
        List<String> values = IntStream.range(1, 101)
                .mapToObj(number -> new UUID(0, number).toString()).toList();
        List<SkuId> skuIds = values.stream().map(UUID::fromString).map(SkuId::new).toList();
        Mockito.when(inventoryRepository.findByIds(skuIds)).thenReturn(List.of());
        Mockito.when(inventoryReservationRepository.findBySkuIds(skuIds)).thenReturn(List.of());
        // When
        MvcTestResult result = mvc.get().uri(PATH).param("skuId", values.toArray(String[]::new))
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        // Then
        Assertions.assertThat(result).hasStatusOk();
        JsonNode json = JSON_MAPPER.readTree(result.getResponse().getContentAsString());
        Assertions.assertThat(json.size()).isEqualTo(100);
        for (int index = 0; index < values.size(); index++) {
            Assertions.assertThat(json.get(index).path("skuId").asText()).isEqualTo(values.get(index));
            Assertions.assertThat(json.get(index).path("available").asLong()).isZero();
        }
    }

    @Test
    @DisplayName("未指定・空・大文字・短縮UUID・CSV・重複・別パラメータ・101件をDBアクセス前に拒否する")
    void rejectsMalformedQueries() throws Exception {
        // Given
        String[] tooMany = IntStream.range(1, 102).mapToObj(number -> new UUID(0, number).toString())
                .toArray(String[]::new);
        List<String> malformed = List.of(PATH, PATH + "?skuId=", PATH + "?skuId=AAAAAAAA-2222-4222-8222-222222222222",
                PATH + "?skuId=1-1-1-1-1", PATH + "?skuId=" + FIRST + "," + SECOND,
                PATH + "?skuId=" + FIRST + "&skuId=" + FIRST,
                PATH + "?skuId=" + FIRST + "&unsupported=fixture-sensitive");
        List<MvcTestResult> results = new ArrayList<>();
        // When
        for (String uri : malformed) {
            results.add(mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange());
        }
        results.add(mvc.get().uri(PATH).param("skuId", tooMany)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange());
        // Then
        for (MvcTestResult result : results) {
            assertProblem(result, 400, "BAD_REQUEST");
        }
        Mockito.verifyNoInteractions(inventoryRepository, inventoryReservationRepository, transactionManager);
    }

    @Test
    @DisplayName("匿名・無効トークン・別client/subject/scopeを拒否し、他のパスとメソッドも公開しない")
    void deniesUnauthorizedRequests() throws Exception {
        // Given
        Mockito.when(decoder.decode("invalid")).thenThrow(new BadJwtException("fixture-sensitive"));
        Mockito.when(decoder.decode("wrong-client")).thenReturn(token("other-client", "fixture-subject", "ec.inventory.read"));
        Mockito.when(decoder.decode("wrong-subject")).thenReturn(token("ec-inventory", "other-subject", "ec.inventory.read"));
        Mockito.when(decoder.decode("wrong-scope")).thenReturn(token("ec-inventory", "fixture-subject", "ec.inventory.write"));
        // When
        MvcTestResult anonymous = mvc.get().uri(PATH).param("skuId", FIRST).exchange();
        MvcTestResult wrongMethod = mvc.post().uri(PATH).param("skuId", FIRST)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        MvcTestResult otherResource = mvc.get().uri("/inventories").header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        MvcTestResult head = mvc.head().uri(PATH).param("skuId", FIRST)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        // Then
        assertProblem(anonymous, 401, "UNAUTHORIZED");
        Assertions.assertThat(anonymous).hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        assertProblem(wrongMethod, 403, "FORBIDDEN");
        assertProblem(otherResource, 403, "FORBIDDEN");
        Assertions.assertThat(head).hasStatus(403);
        for (String tokenValue : List.of("invalid", "wrong-client", "wrong-subject", "wrong-scope")) {
            assertProblem(mvc.get().uri(PATH).param("skuId", FIRST)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenValue).exchange(), 401, "UNAUTHORIZED");
        }
        Mockito.verifyNoInteractions(inventoryRepository, inventoryReservationRepository, transactionManager);
    }

    @Test
    @DisplayName("JSON以外のAcceptには安全な406を返してDBに到達させない")
    void rejectsUnsupportedResponseFormat() throws Exception {
        // Given
        // When
        MvcTestResult result = mvc.get().uri(PATH).param("skuId", FIRST)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).header(HttpHeaders.ACCEPT, "text/plain").exchange();
        // Then
        assertProblem(result, 406, "NOT_ACCEPTABLE");
        Mockito.verifyNoInteractions(inventoryRepository, inventoryReservationRepository, transactionManager);
    }

    @Test
    @DisplayName("DB依存障害を0件または成功に変換せず安全な503にする")
    void rejectsUnavailableDependency() throws Exception {
        // Given
        Mockito.when(inventoryRepository.findByIds(List.of(new SkuId(UUID.fromString(FIRST)))))
                .thenThrow(new DataAccessResourceFailureException("fixture-sensitive"));
        // When
        MvcTestResult result = mvc.get().uri(PATH).param("skuId", FIRST)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        MvcTestResult repeated = mvc.get().uri(PATH).param("skuId", FIRST)
                .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION).exchange();
        // Then
        String instance = assertProblem(result, 503, "SERVICE_UNAVAILABLE");
        String repeatedInstance = assertProblem(repeated, 503, "SERVICE_UNAVAILABLE");
        Assertions.assertThat(instance).isNotEqualTo(repeatedInstance);
        Mockito.verifyNoInteractions(inventoryReservationRepository);
    }

    private Jwt token(String client, String subject, String scope) {
        Instant now = Instant.now();
        return Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer("https://issuer.example/realms/m2m").subject(subject)
                .audience(List.of("inventory-api")).issuedAt(now.minusSeconds(1)).expiresAt(now.plusSeconds(60))
                .claim("azp", client).claim("typ", "Bearer").claim("scope", scope).build();
    }

    private String assertProblem(MvcTestResult result, int status, String code) throws Exception {
        Assertions.assertThat(result).hasStatus(status).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Assertions.assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
        String body = result.getResponse().getContentAsString();
        JsonNode json = JSON_MAPPER.readTree(body);
        Assertions.assertThat(json.size()).isEqualTo(7);
        Assertions.assertThat(json.path("type").asText()).isEqualTo("about:blank");
        Assertions.assertThat(json.path("title").asText()).isNotBlank();
        Assertions.assertThat(json.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(json.path("detail").asText()).isNotBlank();
        String instance = json.path("instance").asText();
        Assertions.assertThat(instance).startsWith("urn:uuid:");
        Assertions.assertThat(json.path("code").asText()).isEqualTo(code);
        String correlation = json.path("correlationId").asText();
        for (String value : List.of(instance.substring("urn:uuid:".length()), correlation)) {
            UUID uuid = UUID.fromString(value);
            Assertions.assertThat(uuid.toString()).isEqualTo(value);
            Assertions.assertThat(uuid.version()).isEqualTo(4);
            Assertions.assertThat(uuid.variant()).isEqualTo(2);
        }
        Assertions.assertThat(instance).isNotEqualTo("urn:uuid:" + correlation);
        Assertions.assertThat(body).doesNotContain("fixture-sensitive", "fixture-token", FIRST, SECOND);
        return instance;
    }
}
