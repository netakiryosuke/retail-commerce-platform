package com.netakiryosuke.mockpsp.presentation;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "server.address=127.0.0.1", "management.health.db.enabled=false",
                "psp.security.enabled=true", "psp.security.issuer=https://example.invalid/realms/m2m",
                "psp.security.subject=fixture-sub", "psp.security.merchant-id=fixture-merchant"})
class PaymentMethodRestControllerHttpTest {
    private static final String MERCHANT = "fixture-merchant";
    private static final String CUSTOMER = "00000000-0000-7000-8000-000000000001";
    private static final String METHOD = "00000000-0000-7000-8000-000000000002";
    private static final String OTHER = "00000000-0000-7000-8000-000000000003";
    private static final PaymentCustomerId CUSTOMER_ID = new PaymentCustomerId(UUID.fromString(CUSTOMER));
    private static final PaymentMethodId METHOD_ID = new PaymentMethodId(UUID.fromString(METHOD));
    private static final String PATH = "/payment-customers/" + CUSTOMER + "/payment-methods/" + METHOD;
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final KeyPair TRUSTED = keyPair();
    private static final HttpServer JWKS = jwks();

    @MockitoBean
    private DataSource dataSource;

    @MockitoBean
    private PaymentCustomerRepository paymentCustomerRepository;

    @MockitoBean
    private PlatformTransactionManager transactionManager;

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("psp.security.jwk-set-uri", () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/jwks");
    }

    @AfterAll
    static void stopJwks() {
        JWKS.stop(0);
    }

    @BeforeEach
    void prepare() {
        Mockito.when(transactionManager.getTransaction(Mockito.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @Test
    @DisplayName("実署名と正しいscopeで商店内の支払手段を読み、公開済み6属性のみを返す")
    void returnsAuthorizedAttributes() throws Exception {
        // Given
        PaymentCustomer customer = customer(MERCHANT);
        Mockito.when(paymentCustomerRepository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID)).thenReturn(Optional.of(customer));
        String token = token(TRUSTED, "fixture-sub", "psp.method.read");
        // When
        HttpResponse<String> response = request("GET", PATH, token);
        // Then
        Assertions.assertThat(response.statusCode()).isEqualTo(200);
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode json = JSON.readTree(response.body());
        Assertions.assertThat(json.size()).isEqualTo(6);
        Assertions.assertThat(json.path("id").asText()).isEqualTo(METHOD);
        Assertions.assertThat(json.path("customerId").asText()).isEqualTo(CUSTOMER);
        Assertions.assertThat(json.path("state").asText()).isEqualTo("ACTIVE");
        Assertions.assertThat(json.path("brand").asText()).isEqualTo("MOCK VISA");
        Assertions.assertThat(json.path("lastFour").asText()).isEqualTo("0001");
        Assertions.assertThat(Instant.parse(json.path("createdAt").asText())).isEqualTo(CREATED_AT);
        Assertions.assertThat(response.body()).doesNotContain("mockInstrumentCode", "merchantId", "MOCK_VISA", "paymentMethods", token);
        Mockito.verify(paymentCustomerRepository).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
        Mockito.verify(transactionManager).getTransaction(Mockito.argThat(definition ->
                definition.isReadOnly() && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("未認証・誤署名・別主体・別scopeと未公開HTTPを永続化アクセス前に拒否する")
    void rejectsUnauthorizedOperations() throws Exception {
        // Given
        String readToken = token(TRUSTED, "fixture-sub", "psp.method.read");
        String otherScope = token(TRUSTED, "fixture-sub", "psp.customer.read");
        // When
        HttpResponse<String> anonymous = request("GET", PATH, null);
        HttpResponse<String> wrongSignature = request("GET", PATH, token(keyPair(), "fixture-sub", "psp.method.read"));
        HttpResponse<String> wrongSubject = request("GET", PATH, token(TRUSTED, "other-sub", "psp.method.read"));
        HttpResponse<String> wrongScope = request("GET", PATH, otherScope);
        HttpResponse<String> write = request("POST", PATH, readToken);
        HttpResponse<String> directError = request("GET", "/error", readToken);
        HttpResponse<String> sibling = request("GET", "/payment-customers/" + CUSTOMER, readToken);
        // Then
        for (HttpResponse<String> response : List.of(anonymous, wrongSignature, wrongSubject)) {
            assertProblem(response, 401, "UNAUTHORIZED");
            Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        }
        for (HttpResponse<String> response : List.of(wrongScope, write, directError, sibling)) {
            assertProblem(response, 403, "FORBIDDEN");
        }
        Mockito.verifyNoInteractions(paymentCustomerRepository, transactionManager);
    }

    @Test
    @DisplayName("非正規UUIDを400、対象なしと別顧客所属手段を404にし内部値を返さない")
    void rejectsMalformedAndMissingResources() throws Exception {
        // Given
        String readToken = token(TRUSTED, "fixture-sub", "psp.method.read");
        Mockito.when(paymentCustomerRepository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID))
                .thenReturn(Optional.empty(), Optional.of(customer(MERCHANT)));
        // When
        HttpResponse<String> malformed = request("GET", PATH.replace(METHOD, "1-1-1-1-1"), readToken);
        HttpResponse<String> missing = request("GET", PATH, readToken);
        HttpResponse<String> wrongMethod = request("GET", PATH.replace(METHOD, OTHER), readToken);
        // Then
        assertProblem(malformed, 400, "BAD_REQUEST");
        assertProblem(missing, 404, "NOT_FOUND");
        assertProblem(wrongMethod, 404, "NOT_FOUND");
        Assertions.assertThat(JSON.readTree(missing.body()).path("instance").asText())
                .isNotEqualTo(JSON.readTree(wrongMethod.body()).path("instance").asText());
        Mockito.verify(paymentCustomerRepository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, CUSTOMER_ID);
    }

    @Test
    @DisplayName("商店不一致のDB復元異常を入力不正にせず、DB障害を安全な503にする")
    void rejectsPersistenceFailures() throws Exception {
        // Given
        String readToken = token(TRUSTED, "fixture-sub", "psp.method.read");
        Mockito.when(paymentCustomerRepository.findByMerchantIdAndId(MERCHANT, CUSTOMER_ID))
                .thenReturn(Optional.of(customer("other-merchant")))
                .thenThrow(new DataAccessResourceFailureException("fixture-private-database"));
        // When
        HttpResponse<String> mismatch = request("GET", PATH, readToken);
        HttpResponse<String> unavailable = request("GET", PATH, readToken);
        // Then
        assertProblem(mismatch, 500, "INTERNAL_SERVER_ERROR");
        assertProblem(unavailable, 503, "SERVICE_UNAVAILABLE");
        Assertions.assertThat(mismatch.body() + unavailable.body()).doesNotContain("other-merchant", "fixture-private-database");
    }

    private static PaymentCustomer customer(String merchant) {
        return PaymentCustomer.register(CUSTOMER_ID, merchant, new MerchantCustomerReference(UUID.fromString(OTHER)))
                .registerPaymentMethod(METHOD_ID, MockInstrumentCode.MOCK_VISA, CREATED_AT);
    }

    private HttpResponse<String> request(String method, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        Assertions.assertThat(response.statusCode()).isEqualTo(status);
        Assertions.assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode body = JSON.readTree(response.body());
        Assertions.assertThat(body.size()).isEqualTo(7);
        Assertions.assertThat(body.path("type").asText()).isEqualTo("about:blank");
        Assertions.assertThat(body.path("title").asText()).isNotBlank();
        Assertions.assertThat(body.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(body.path("detail").asText()).isNotBlank();
        Assertions.assertThat(body.path("instance").asText()).matches("urn:uuid:[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}");
        Assertions.assertThat(body.path("code").asText()).isEqualTo(code);
        Assertions.assertThat(body.path("correlationId").asText()).isNotBlank();
        Assertions.assertThat(response.body()).doesNotContain(CUSTOMER, METHOD, MERCHANT, "fixture-sub");
    }

    private static KeyPair keyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException("Fixture signing key unavailable", exception);
        }
    }

    private static HttpServer jwks() {
        try {
            byte[] body = new JWKSet(new RSAKey.Builder((RSAPublicKey) TRUSTED.getPublic()).keyID("fixture").build())
                    .toString().getBytes(StandardCharsets.UTF_8);
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/jwks", exchange -> {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.start();
            return server;
        } catch (Exception exception) {
            throw new IllegalStateException("Fixture JWKS unavailable", exception);
        }
    }

    private static String token(KeyPair pair, String subject, String scope) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("https://example.invalid/realms/m2m")
                .subject(subject).audience("psp-api").claim("azp", "ec-psp").claim("typ", "Bearer")
                .claim("scope", scope).issueTime(Date.from(now.minusSeconds(1)))
                .expirationTime(Date.from(now.plusSeconds(299))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID("fixture").build(), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) pair.getPrivate()));
        return jwt.serialize();
    }
}
