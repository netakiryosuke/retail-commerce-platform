package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.configuration.CoreCostMethodAuthorization;
import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import com.netakiryosuke.productmaster.domain.valueobject.SkuId;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.flyway.enabled=false",
        "product.security.core-cost.issuer=https://idp.example.invalid/realms/m2m",
        "product.security.core-cost.subjects[0]=fixture-service-account"
})
class SkuCostMethodSecurityTest {
    private static final String ISSUER = "https://idp.example.invalid/realms/m2m";
    private static final String SUBJECT = "fixture-service-account";
    private static final String AUTHORITY = "SCOPE_core.cost.read";
    private final UUID skuId = UUID.randomUUID();
    private final Instant shipmentOccurredAt = Instant.parse("2027-01-01T00:00:00Z");

    @Autowired
    private SkuCostApplicationService skuCostApplicationService;

    @MockitoBean
    private SkuCostRepository skuCostRepository;

    @MockitoBean
    private DataSource dataSource;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("許可された機械主体だけがMethod Securityを通り読み取り専用トランザクションで原価を照会する")
    void permitsExactCoreAccount() throws Exception {
        // Given
        Connection connection = Mockito.mock(Connection.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getAutoCommit()).thenReturn(true);
        SkuCost cost = new SkuCost(UUID.randomUUID(), skuId, 0, shipmentOccurredAt.minusSeconds(1),
                null, 0, shipmentOccurredAt.minusSeconds(1));
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(List.of(skuId), shipmentOccurredAt))
                .thenAnswer(invocation -> {
                    Assertions.assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    Assertions.assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                    return List.of(cost);
                });
        authenticate(token(Map.of(), AUTHORITY));

        // When
        List<SkuCost> result = skuCostApplicationService.lookupEffectiveCosts(List.of(new SkuId(skuId)), shipmentOccurredAt);

        // Then
        Assertions.assertThat(AopUtils.isAopProxy(skuCostApplicationService)).isTrue();
        Assertions.assertThat(result).containsExactly(cost);
        Mockito.verify(skuCostRepository).findBySkuIdInAndEffectiveAt(List.of(skuId), shipmentOccurredAt);
        Mockito.verifyNoMoreInteractions(skuCostRepository);
        Mockito.verify(connection).setReadOnly(true);
        Mockito.verify(connection).commit();
    }

    @Test
    @DisplayName("未認証・JWT以外の認証および必要権限なしではDBにも原価Repositoryにも到達しない")
    void deniesUntrustedAuthentication() {
        // Given
        SecurityContextHolder.clearContext();

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(
                List.of(new SkuId(skuId)), shipmentOccurredAt))
                .isInstanceOfAny(AuthenticationCredentialsNotFoundException.class, AccessDeniedException.class);
        authenticate(UsernamePasswordAuthenticationToken.authenticated("fixture", "fixture",
                List.of(new SimpleGrantedAuthority(AUTHORITY))));
        assertDenied();
        authenticate(token(Map.of(), "SCOPE_product.cost.read"));
        assertDenied();
        JwtAuthenticationToken unauthenticated = token(Map.of(), AUTHORITY);
        unauthenticated.setAuthenticated(false);
        authenticate(unauthenticated);
        assertDenied();
        Mockito.verifyNoInteractions(dataSource, skuCostRepository);
    }

    @Test
    @DisplayName("別Realm・別client・未許可subject・混合audience・過剰scope・期限切れは原価読取前に拒否する")
    void deniesForeignClaims() {
        // Given
        Instant now = Clock.systemUTC().instant();
        List<Map<String, Object>> invalid = List.of(
                Map.of("iss", "https://idp.example.invalid/realms/staff"),
                Map.of("iss", "https://idp.example.invalid/realms/customer"),
                Map.of("azp", "ec-psp"),
                Map.of("sub", "unregistered-account"),
                Map.of("aud", List.of("product-api")),
                Map.of("aud", List.of("product-internal", "product-api")),
                Map.of("scope", "core.cost.read product.cost.read"),
                Map.of("scope", "core.cost.read.other"),
                Map.of("typ", "ID"),
                Map.of("exp", now.minusSeconds(1)));

        // When・Then
        for (Map<String, Object> claims : invalid) {
            authenticate(token(claims, AUTHORITY));
            assertDenied();
        }
        Mockito.verifyNoInteractions(dataSource, skuCostRepository);
    }

    @Test
    @DisplayName("信頼issuer設定なし・許可主体なしでは正しい形式の認証も許可しない")
    void deniesMissingTrustConfiguration() {
        // Given
        CoreCostMethodAuthorization missingIssuer = new CoreCostMethodAuthorization(new MockEnvironment());
        CoreCostMethodAuthorization emptyAllowlist = new CoreCostMethodAuthorization(new MockEnvironment()
                .withProperty("product.security.core-cost.issuer", ISSUER));
        authenticate(token(Map.of(), AUTHORITY));

        // When・Then
        Assertions.assertThat(missingIssuer.canLookup()).isFalse();
        Assertions.assertThat(emptyAllowlist.canLookup()).isFalse();
    }

    @Test
    @DisplayName("信頼設定があってもSecurityContextに認証がなければ明示拒否する")
    void deniesEmptySecurityContext() {
        // Given
        SecurityContextHolder.clearContext();
        CoreCostMethodAuthorization authorization = new CoreCostMethodAuthorization(new MockEnvironment()
                .withProperty("product.security.core-cost.issuer", ISSUER)
                .withProperty("product.security.core-cost.subjects[0]", SUBJECT));

        // When・Then
        Assertions.assertThat(authorization.canLookup()).isFalse();
    }

    private void assertDenied() {
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(
                List.of(new SkuId(skuId)), shipmentOccurredAt)).isInstanceOf(AccessDeniedException.class);
    }

    private static void authenticate(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static JwtAuthenticationToken token(Map<String, Object> overrides, String authority) {
        Instant now = Clock.systemUTC().instant();
        Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "RS256")
                .issuer(ISSUER).subject(SUBJECT).audience(List.of("product-internal"))
                .issuedAt(now.minusSeconds(60)).expiresAt(now.plusSeconds(120))
                .claim("typ", "Bearer").claim("azp", "core-product-cost").claim("scope", "core.cost.read")
                .claims(claims -> claims.putAll(overrides)).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority)));
    }
}
