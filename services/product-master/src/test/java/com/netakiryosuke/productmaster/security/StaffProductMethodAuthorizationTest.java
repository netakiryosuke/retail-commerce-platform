package com.netakiryosuke.productmaster.security;

import com.netakiryosuke.productmaster.application.port.StaffTokenIntrospection;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class StaffProductMethodAuthorizationTest {
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("現行権限照会と署名照合のBeanが揃わない場合は認可しない")
    void missingBeanFailsClosed() {
        // Given
        Jwt jwt = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        ObjectProvider<StaffProductCurrentness> currentness = Mockito.mock(ObjectProvider.class);
        ObjectProvider<StaffTokenIntrospection> introspection = Mockito.mock(ObjectProvider.class);
        StaffProductCurrentness checker = Mockito.mock(StaffProductCurrentness.class);
        StaffTokenIntrospection introspector = Mockito.mock(StaffTokenIntrospection.class);
        StaffProductMethodAuthorization authorization = new StaffProductMethodAuthorization(currentness, introspection);

        // When・Then
        Assertions.assertThat(writeChecks(authorization).values()).noneMatch(BooleanSupplier::getAsBoolean);
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Mockito.when(currentness.getIfUnique()).thenReturn(checker);
        Assertions.assertThat(writeChecks(authorization).values()).noneMatch(BooleanSupplier::getAsBoolean);
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Mockito.when(currentness.getIfUnique()).thenReturn(null);
        Mockito.when(introspection.getIfUnique()).thenReturn(introspector);
        Assertions.assertThat(writeChecks(authorization).values()).noneMatch(BooleanSupplier::getAsBoolean);
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Mockito.verifyNoInteractions(checker, introspector);
    }

    @Test
    @DisplayName("変更操作ごとに専用roleを検証し他操作へ権限を流用しない")
    void mapsEachWriteToExactRole() {
        // Given
        Jwt jwt = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture").build();
        ObjectProvider<StaffProductCurrentness> currentness = Mockito.mock(ObjectProvider.class);
        ObjectProvider<StaffTokenIntrospection> introspection = Mockito.mock(ObjectProvider.class);
        StaffProductCurrentness checker = Mockito.mock(StaffProductCurrentness.class);
        StaffTokenIntrospection introspector = Mockito.mock(StaffTokenIntrospection.class);
        Mockito.when(currentness.getIfUnique()).thenReturn(checker);
        Mockito.when(introspection.getIfUnique()).thenReturn(introspector);
        StaffProductMethodAuthorization authorization = new StaffProductMethodAuthorization(currentness, introspection);
        Map<StaffProductClaim, BooleanSupplier> checks = writeChecks(authorization);

        // When
        // Then
        Assertions.assertThat(checks.values()).noneMatch(BooleanSupplier::getAsBoolean);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("staff", "not-a-jwt", List.of()));
        Assertions.assertThat(checks.values()).noneMatch(BooleanSupplier::getAsBoolean);
        Mockito.verifyNoInteractions(checker, introspector);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        for (StaffProductClaim allowed : checks.keySet()) {
            Mockito.reset(checker);
            Mockito.when(checker.matches(Mockito.eq("fixture-token"), Mockito.eq(allowed), Mockito.any())).thenReturn(true);
            for (Map.Entry<StaffProductClaim, BooleanSupplier> check : checks.entrySet()) {
                Assertions.assertThat(check.getValue().getAsBoolean()).isEqualTo(check.getKey() == allowed);
            }
            Assertions.assertThat(authorization.canReadBrand()).isFalse();
        }
    }

    private Map<StaffProductClaim, BooleanSupplier> writeChecks(StaffProductMethodAuthorization authorization) {
        return Map.of(StaffProductClaim.BRAND_WRITE, authorization::canWriteBrand,
                StaffProductClaim.PRODUCT_WRITE, authorization::canWriteProduct,
                StaffProductClaim.CATEGORY_WRITE, authorization::canWriteCategory,
                StaffProductClaim.TAX_RATE_WRITE, authorization::canWriteTaxRate,
                StaffProductClaim.COST_WRITE, authorization::canWriteCost);
    }
}
