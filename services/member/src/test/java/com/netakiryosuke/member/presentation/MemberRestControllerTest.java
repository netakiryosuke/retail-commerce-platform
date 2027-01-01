package com.netakiryosuke.member.presentation;

import com.netakiryosuke.member.application.service.MemberApplicationService;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.springframework.aop.support.AopUtils;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "server.address=127.0.0.1"})
class MemberRestControllerTest {
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final KeyPair KEY_PAIR = keyPair();
    private static final AtomicReference<String> TOKEN = new AtomicReference<>();
    private static final AtomicInteger USERINFO_STATUS = new AtomicInteger(200);
    private static final AtomicInteger USERINFO_CALLS = new AtomicInteger();
    private static final AtomicInteger USERINFO_REJECT_AFTER = new AtomicInteger(Integer.MAX_VALUE);
    private static final AtomicReference<Boolean> VERIFIED = new AtomicReference<>(true);
    private static final AtomicReference<String> CURRENT_SUBJECT = new AtomicReference<>();
    private static final AtomicReference<String> CURRENT_EMAIL = new AtomicReference<>();
    private static final AtomicReference<Boolean> MALFORMED = new AtomicReference<>(false);
    private static final AtomicInteger REDIRECT_HITS = new AtomicInteger();
    private static final HttpServer IDP = startIdp();
    private static final String ISSUER = "http://127.0.0.1:" + IDP.getAddress().getPort() + "/realms/customer";
    private static final UUID MEMBER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID MEMBER_CODE = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String SUBJECT = "fixture-customer";

    @MockitoBean
    private DataSource dataSource;
    @MockitoBean
    private PlatformTransactionManager transactionManager;
    @MockitoBean
    private MemberRepository memberRepository;
    @MockitoBean
    private MemberIdentityLinkRepository identityRepository;
    @LocalServerPort
    private int port;
    @Autowired
    private MemberApplicationService memberApplicationService;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("member.security.customer.issuer", () -> ISSUER);
    }

    @AfterAll
    static void stopIdp() {
        IDP.stop(0);
    }

    @BeforeEach
    void prepare() {
        USERINFO_STATUS.set(200);
        USERINFO_CALLS.set(0);
        USERINFO_REJECT_AFTER.set(Integer.MAX_VALUE);
        VERIFIED.set(true);
        CURRENT_SUBJECT.set(SUBJECT);
        CURRENT_EMAIL.set("fixture@example.test");
        MALFORMED.set(false);
        REDIRECT_HITS.set(0);
        TransactionStatus transactionStatus = Mockito.mock(TransactionStatus.class);
        Mockito.when(transactionManager.getTransaction(Mockito.any(TransactionDefinition.class))).thenAnswer(invocation -> {
            Assertions.assertThat(USERINFO_CALLS.get()).isPositive();
            return transactionStatus;
        });
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, MEMBER_ID)));
        Mockito.when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                new Member.Provisional(MEMBER_ID, MEMBER_CODE, 0, new Consent("2026-12", Instant.EPOCH))));
    }

    @Test
    @DisplayName("実署名token・現在の確認済みメール・本人対応でのみ会員を取得し、共有cacheを禁止する")
    void authenticatedOwnMember() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        // When
        HttpResponse<String> response = request(MEMBER_ID, token);
        // Then
        Assertions.assertThat(response.statusCode()).isEqualTo(200);
        Assertions.assertThat(response.headers().firstValue("ETag")).contains("\"0\"");
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode responseBody = JSON_MAPPER.readTree(response.body());
        Assertions.assertThat(responseBody.path("memberId").asString()).isEqualTo(MEMBER_ID.toString());
        Assertions.assertThat(responseBody.path("verifiedEmail").asString()).isEqualTo("fixture@example.test");
        Assertions.assertThat(responseBody).isEqualTo(JSON_MAPPER.readTree("""
                {
                  "memberId": "018f0000-0000-7000-8000-000000000001",
                  "memberCode": "11111111-1111-4111-8111-111111111111",
                  "status": "PROVISIONAL",
                  "version": 0,
                  "withdrawalPending": false,
                  "profile": null,
                  "consent": {
                    "termsVersion": "2026-12",
                    "acceptedAt": "1970-01-01T00:00:00Z",
                    "newsletter": false,
                    "directMail": false
                  },
                  "verifiedEmail": "fixture@example.test"
                }
                """));
        Assertions.assertThat(response.body()).doesNotContain(SUBJECT, token);
        Assertions.assertThat(USERINFO_CALLS.get()).isEqualTo(1);
        Mockito.verify(identityRepository, Mockito.times(2)).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository, Mockito.times(2)).findById(MEMBER_ID);
        ArgumentCaptor<TransactionDefinition> definitions = ArgumentCaptor.forClass(TransactionDefinition.class);
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(definitions.capture());
        Assertions.assertThat(definitions.getAllValues()).allSatisfy(definition -> {
            Assertions.assertThat(definition.isReadOnly()).isTrue();
            Assertions.assertThat(definition.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        });
        Mockito.verify(transactionManager, Mockito.times(2)).commit(Mockito.any(TransactionStatus.class));
    }

    @Test
    @DisplayName("本会員はDomainのプロフィールと同意を従来のHTTP契約どおり取得する")
    void fullMemberPreservesWireRepresentation() throws Exception {
        // Given
        Member.Full member = new Member.Full(MEMBER_ID, MEMBER_CODE, 1,
                new Consent("2026-12", Instant.EPOCH, true, false),
                new Profile("Fixture Name", "Fixture Kana", LocalDate.of(2000, 1, 1),
                        "000", "Fixture Address", null));
        Mockito.when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member));
        String token = accessToken("member-api", "storefront", "openid email member.read");

        // When
        HttpResponse<String> response = request(MEMBER_ID, token);

        // Then
        Assertions.assertThat(response.statusCode()).isEqualTo(200);
        Assertions.assertThat(response.headers().firstValue("ETag")).contains("\"1\"");
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        Assertions.assertThat(JSON_MAPPER.readTree(response.body())).isEqualTo(JSON_MAPPER.readTree("""
                {
                  "memberId": "018f0000-0000-7000-8000-000000000001",
                  "memberCode": "11111111-1111-4111-8111-111111111111",
                  "status": "FULL",
                  "version": 1,
                  "withdrawalPending": false,
                  "profile": {
                    "name": "Fixture Name",
                    "kana": "Fixture Kana",
                    "birthDate": "2000-01-01",
                    "phone": "000",
                    "address": "Fixture Address",
                    "gender": null
                  },
                  "consent": {
                    "termsVersion": "2026-12",
                    "acceptedAt": "1970-01-01T00:00:00Z",
                    "newsletter": true,
                    "directMail": false
                  },
                  "verifiedEmail": "fixture@example.test"
                }
                """));
        Assertions.assertThat(response.body()).doesNotContain(SUBJECT, token);
        Assertions.assertThat(USERINFO_CALLS.get()).isEqualTo(1);
        Mockito.verify(identityRepository, Mockito.times(2)).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository, Mockito.times(2)).findById(MEMBER_ID);
    }

    @Test
    @DisplayName("次のHTTPリクエストでメールが変更されていれば以前の確認済み値を再利用しない")
    void separateRequestsReverifyCurrentIdentity() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        HttpResponse<String> first = request(MEMBER_ID, token);
        CURRENT_EMAIL.set("next@example.test");

        // When
        HttpResponse<String> second = request(MEMBER_ID, token);

        // Then
        Assertions.assertThat(first.statusCode()).isEqualTo(200);
        Assertions.assertThat(second.statusCode()).isEqualTo(200);
        Assertions.assertThat(JSON_MAPPER.readTree(first.body()).path("verifiedEmail").asString())
                .isEqualTo("fixture@example.test");
        Assertions.assertThat(JSON_MAPPER.readTree(second.body()).path("verifiedEmail").asString())
                .isEqualTo("next@example.test");
        Assertions.assertThat(USERINFO_CALLS.get()).isEqualTo(2);
        Mockito.verify(memberRepository, Mockito.times(4)).findById(MEMBER_ID);
    }

    @Test
    @DisplayName("認証時点に有効なリクエストは一度だけ照会しその後の失効は次のリクエストで拒否する")
    void revocationAfterCurrentnessCheckRejectsNextRequest() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        USERINFO_REJECT_AFTER.set(1);

        // When
        HttpResponse<String> first = request(MEMBER_ID, token);
        HttpResponse<String> second = request(MEMBER_ID, token);

        // Then
        Assertions.assertThat(first.statusCode()).isEqualTo(200);
        Assertions.assertThat(JSON_MAPPER.readTree(first.body()).path("verifiedEmail").asString())
                .isEqualTo("fixture@example.test");
        assertProblem(second, 403, "FORBIDDEN", "Forbidden", "The requested operation is not permitted.");
        Assertions.assertThat(USERINFO_CALLS.get()).isEqualTo(2);
        Mockito.verify(identityRepository, Mockito.times(2)).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository, Mockito.times(2)).findById(MEMBER_ID);
        Mockito.verify(transactionManager, Mockito.times(2)).getTransaction(Mockito.any(TransactionDefinition.class));
    }

    @Test
    @DisplayName("未認証・期限切れ・別audience/client・権限なし・改ざん署名をIdP照会前に拒否する")
    void rejectedTokensNeverLookup() throws Exception {
        // Given
        Instant now = Clock.systemUTC().instant();
        String expired = accessToken("member-api", "storefront", "openid email member.read",
                now.minusSeconds(120), now.minusSeconds(60));
        String wrongAudience = accessToken("member-admin-api", "storefront", "openid email member.read");
        String wrongClient = accessToken("member-api", "member-admin", "openid email member.read");
        String noRead = accessToken("member-api", "storefront", "openid email");
        String signed = accessToken("member-api", "storefront", "openid email member.read");
        String tampered = signed.substring(0, signed.lastIndexOf('.') + 1) + "AA";
        // When
        List<HttpResponse<String>> responses = List.of(request(MEMBER_ID, null),
                request(MEMBER_ID, expired), request(MEMBER_ID, wrongAudience), request(MEMBER_ID, wrongClient),
                request(MEMBER_ID, noRead), request(MEMBER_ID, tampered));
        // Then
        Assertions.assertThat(responses.stream().map(HttpResponse::statusCode)).containsExactly(401, 401, 401, 401, 403, 401);
        for (HttpResponse<String> response : responses) {
            if (response.statusCode() == 401) {
                assertProblem(response, 401, "UNAUTHORIZED", "Unauthorized", "Authentication is required.");
                Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
            } else {
                assertProblem(response, 403, "FORBIDDEN", "Forbidden", "The requested operation is not permitted.");
            }
            Assertions.assertThat(response.body()).doesNotContain(expired, wrongAudience, wrongClient, noRead, tampered);
        }
        Assertions.assertThat(USERINFO_CALLS.get()).isZero();
        Mockito.verifyNoInteractions(transactionManager, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("他人のUUID・未登録本人は同じ404で個人情報を返さない")
    void otherAndUnregistered() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        // When
        HttpResponse<String> other = request(UUID.randomUUID(), token);
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        HttpResponse<String> unregistered = request(MEMBER_ID, token);
        // Then
        String firstInstance = assertProblem(other, 404, "NOT_FOUND", "Not Found", "The requested resource is not available.");
        String secondInstance = assertProblem(unregistered, 404, "NOT_FOUND", "Not Found", "The requested resource is not available.");
        Assertions.assertThat(firstInstance).isNotEqualTo(secondInstance);
        Assertions.assertThat(other.body()).doesNotContain("fixture@example.test");
        Assertions.assertThat(unregistered.body()).doesNotContain("fixture@example.test");
        Mockito.verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("IdPの現在無効と依存障害を区別して会員DBを参照せず拒否する")
    void currentIdentityFailures() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        // When
        USERINFO_STATUS.set(401);
        HttpResponse<String> invalid = request(MEMBER_ID, token);
        USERINFO_STATUS.set(200);
        VERIFIED.set(false);
        HttpResponse<String> unverified = request(MEMBER_ID, token);
        VERIFIED.set(true);
        CURRENT_SUBJECT.set("other-subject");
        HttpResponse<String> mismatched = request(MEMBER_ID, token);
        CURRENT_SUBJECT.set(SUBJECT);
        USERINFO_STATUS.set(503);
        HttpResponse<String> unavailable = request(MEMBER_ID, token);
        // Then
        assertProblem(invalid, 403, "FORBIDDEN", "Forbidden", "The requested operation is not permitted.");
        assertProblem(unverified, 403, "FORBIDDEN", "Forbidden", "The requested operation is not permitted.");
        assertProblem(mismatched, 503, "DEPENDENCY_UNAVAILABLE", "Service Unavailable", "A required service is unavailable.");
        assertProblem(unavailable, 503, "DEPENDENCY_UNAVAILABLE", "Service Unavailable", "A required service is unavailable.");
        Assertions.assertThat(USERINFO_CALLS.get()).isEqualTo(4);
        Mockito.verifyNoInteractions(transactionManager, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("Webフィルターを経由しないApplicationService直接呼出もメソッド認可が拒否する")
    void methodSecurityRejectsReadWithoutScope() {
        // Given
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "fixture", "synthetic", List.of(new SimpleGrantedAuthority("SCOPE_other"))));
        SecurityContextHolder.setContext(context);
        // When
        Throwable memberFailure;
        Throwable emailFailure;
        try {
            memberFailure = Assertions.catchThrowable(() -> memberApplicationService.lookup(MEMBER_ID));
            emailFailure = Assertions.catchThrowable(() -> memberApplicationService.lookupVerifiedEmail(MEMBER_ID));
        } finally {
            SecurityContextHolder.clearContext();
        }
        // Then
        Assertions.assertThat(AopUtils.isAopProxy(memberApplicationService)).isTrue();
        Assertions.assertThat(memberFailure).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(emailFailure).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(USERINFO_CALLS.get()).isZero();
        Mockito.verifyNoInteractions(identityRepository, memberRepository);
    }

    @Test
    @DisplayName("scopeのみ持つ未確認の認証コンテキストでは直接サービスを呼んでもDBやIdPを使わない")
    void methodSecurityRejectsUnverifiedCurrentness() {
        // Given
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "fixture", "synthetic", List.of(new SimpleGrantedAuthority("SCOPE_member.read"))));
        SecurityContextHolder.setContext(context);

        // When
        Throwable failure;
        try {
            failure = Assertions.catchThrowable(() -> memberApplicationService.lookup(MEMBER_ID));
        } finally {
            SecurityContextHolder.clearContext();
        }

        // Then
        Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(USERINFO_CALLS.get()).isZero();
        Mockito.verifyNoInteractions(transactionManager, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("不正メール・不正JSON・リダイレクト応答は依存障害となり転送先にtokenを送らない")
    void rejectsMalformedOrRedirectedUserInfo() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        CURRENT_EMAIL.set("not-an-email");
        // When
        HttpResponse<String> invalidEmail = request(MEMBER_ID, token);
        CURRENT_EMAIL.set("fixture@example.test");
        MALFORMED.set(true);
        HttpResponse<String> malformed = request(MEMBER_ID, token);
        MALFORMED.set(false);
        USERINFO_STATUS.set(302);
        HttpResponse<String> redirect = request(MEMBER_ID, token);
        // Then
        assertProblem(invalidEmail, 503, "DEPENDENCY_UNAVAILABLE", "Service Unavailable", "A required service is unavailable.");
        assertProblem(malformed, 503, "DEPENDENCY_UNAVAILABLE", "Service Unavailable", "A required service is unavailable.");
        assertProblem(redirect, 503, "DEPENDENCY_UNAVAILABLE", "Service Unavailable", "A required service is unavailable.");
        Assertions.assertThat(REDIRECT_HITS.get()).isZero();
        Mockito.verifyNoInteractions(identityRepository, memberRepository);
    }

    @Test
    @DisplayName("UUID正規形式以外の入力を422で拒否し認証基盤・DBへ渡さない")
    void rejectsNonCanonicalMemberId() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        // When
        HttpResponse<String> response = request("1-1-1-1-1?email=private-query-value", token, "text/html");
        // Then
        assertProblem(response, 422, "INVALID_INPUT", "Unprocessable Content", "The request contains invalid input.");
        Assertions.assertThat(response.body()).doesNotContain("1-1-1-1-1", "private-query-value", token);
        Assertions.assertThat(USERINFO_CALLS.get()).isZero();
        Mockito.verifyNoInteractions(identityRepository, memberRepository);
    }

    @Test
    @DisplayName("DB障害と予期しない例外は固定詳細・不透明な発生IDだけを返す")
    void sanitizedDependencyAndUnexpectedFailures() throws Exception {
        // Given
        String token = accessToken("member-api", "storefront", "openid email member.read");
        Mockito.when(memberRepository.findById(MEMBER_ID)).thenThrow(
                new DataAccessResourceFailureException("private-database-value"),
                new IllegalStateException("private-unexpected-value"));
        // When
        HttpResponse<String> dependency = request(MEMBER_ID, token);
        HttpResponse<String> unexpected = request(MEMBER_ID, token);
        // Then
        assertProblem(dependency, 503, "DEPENDENCY_UNAVAILABLE", "Service Unavailable", "A required service is unavailable.");
        assertProblem(unexpected, 500, "INTERNAL_ERROR", "Internal Server Error", "The request could not be completed.");
        Assertions.assertThat(dependency.body()).doesNotContain("private-database-value", token);
        Assertions.assertThat(unexpected.body()).doesNotContain("private-unexpected-value", token);
    }

    @Test
    @DisplayName("非公開Actuatorは404のままProblemDetailを返し内部パスを開示しない")
    void hiddenActuatorProblem() throws Exception {
        // Given
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                "http://127.0.0.1:" + port + "/actuator/private-path-value?token=private-query-value"))
                .header("Accept", "text/html").build();
        // When
        HttpResponse<String> response;
        try (HttpClient client = HttpClient.newHttpClient()) {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        }
        // Then
        assertProblem(response, 404, "NOT_FOUND", "Not Found", "The requested resource is not available.");
        Assertions.assertThat(response.body()).doesNotContain("private-path-value", "private-query-value");
    }

    private String assertProblem(HttpResponse<String> response, int status, String code, String title, String detail)
            throws Exception {
        Assertions.assertThat(response.statusCode()).isEqualTo(status);
        Assertions.assertThat(response.headers().firstValue("Content-Type")).contains("application/problem+json");
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode body = JSON_MAPPER.readTree(response.body());
        Assertions.assertThat(body.size()).isEqualTo(7);
        Assertions.assertThat(body.path("type").asString()).isEqualTo("about:blank");
        Assertions.assertThat(body.path("title").asString()).isEqualTo(title);
        Assertions.assertThat(body.path("status").isIntegralNumber()).isTrue();
        Assertions.assertThat(body.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(body.path("detail").asString()).isEqualTo(detail);
        Assertions.assertThat(body.path("code").asString()).isEqualTo(code);
        String instance = body.path("instance").asString();
        String correlationId = body.path("correlationId").asString();
        Assertions.assertThat(instance).matches("urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
        Assertions.assertThat(correlationId).matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
        Assertions.assertThat(instance).isNotEqualTo("urn:uuid:" + correlationId);
        Assertions.assertThat(response.body()).doesNotContain(MEMBER_ID.toString(), SUBJECT, ISSUER, "fixture@example.test");
        return instance;
    }

    private HttpResponse<String> request(UUID memberId, String token) throws Exception {
        return request(memberId.toString(), token);
    }

    private HttpResponse<String> request(String memberId, String token) throws Exception {
        return request(memberId, token, "application/json");
    }

    private HttpResponse<String> request(String memberId, String token, String accept) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/members/" + memberId)).header("Accept", accept);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static String accessToken(String audience, String client, String scope) throws Exception {
        Instant now = Clock.systemUTC().instant();
        return accessToken(audience, client, scope, now.minusSeconds(1), now.plusSeconds(120));
    }

    private static String accessToken(String audience, String client, String scope, Instant issuedAt, Instant expiresAt)
            throws Exception {
        String header = encoded(JSON_MAPPER.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT", "kid", "fixture")));
        String claims = encoded(JSON_MAPPER.writeValueAsBytes(Map.of(
                "iss", ISSUER, "sub", SUBJECT, "aud", List.of(audience), "azp", client, "typ", "Bearer",
                "scope", scope, "sid", "fixture-session", "iat", issuedAt.getEpochSecond(), "exp", expiresAt.getEpochSecond())));
        String signed = header + "." + claims;
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(KEY_PAIR.getPrivate());
        signature.update(signed.getBytes(StandardCharsets.US_ASCII));
        String token = signed + "." + encoded(signature.sign());
        TOKEN.set(token);
        return token;
    }

    private static KeyPair keyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static HttpServer startIdp() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            RSAPublicKey key = (RSAPublicKey) KEY_PAIR.getPublic();
            server.createContext("/realms/customer/protocol/openid-connect/certs", exchange ->
                    respond(exchange, 200, JSON_MAPPER.writeValueAsBytes(Map.of("keys", List.of(Map.of(
                            "kty", "RSA", "kid", "fixture", "alg", "RS256", "use", "sig",
                            "n", unsigned(key.getModulus()), "e", unsigned(key.getPublicExponent())))))));
            server.createContext("/realms/customer/protocol/openid-connect/userinfo", exchange -> {
                int calls = USERINFO_CALLS.incrementAndGet();
                int status = calls > USERINFO_REJECT_AFTER.get() ? 401 : USERINFO_STATUS.get();
                if (!Objects.equals("Bearer " + TOKEN.get(), exchange.getRequestHeaders().getFirst("Authorization"))) {
                    status = 401;
                }
                if (status == 302) {
                    exchange.getResponseHeaders().add("Location",
                            "http://127.0.0.1:" + server.getAddress().getPort() + "/redirect-target");
                }
                byte[] response = MALFORMED.get() ? "{".getBytes(StandardCharsets.UTF_8)
                        : JSON_MAPPER.writeValueAsBytes(Map.of("sub", CURRENT_SUBJECT.get(),
                                "email_verified", VERIFIED.get(), "email", CURRENT_EMAIL.get()));
                respond(exchange, status, response);
            });
            server.createContext("/redirect-target", exchange -> {
                REDIRECT_HITS.incrementAndGet();
                respond(exchange, 200, new byte[0]);
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        return encoded(bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes);
    }

    private static String encoded(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
