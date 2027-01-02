package com.netakiryosuke.productmaster.security;

import com.netakiryosuke.productmaster.application.port.StaffTokenIntrospection;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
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
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Mockito.when(currentness.getIfUnique()).thenReturn(checker);
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Mockito.when(currentness.getIfUnique()).thenReturn(null);
        Mockito.when(introspection.getIfUnique()).thenReturn(introspector);
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Mockito.verifyNoInteractions(checker, introspector);
    }

    @Test
    @DisplayName("異なる操作の権限は共用せず税率版の権限だけを許可する")
    void keepsReadRolesSeparate() {
        // Given
        Jwt jwt = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        ObjectProvider<StaffProductCurrentness> currentness = Mockito.mock(ObjectProvider.class);
        ObjectProvider<StaffTokenIntrospection> introspection = Mockito.mock(ObjectProvider.class);
        StaffProductCurrentness checker = Mockito.mock(StaffProductCurrentness.class);
        StaffTokenIntrospection introspector = Mockito.mock(StaffTokenIntrospection.class);
        Mockito.when(currentness.getIfUnique()).thenReturn(checker);
        Mockito.when(introspection.getIfUnique()).thenReturn(introspector);
        Mockito.when(checker.matches(Mockito.eq("fixture-token"), Mockito.eq(StaffProductClaim.TAX_RATE_READ),
                Mockito.any())).thenReturn(true);
        StaffProductMethodAuthorization authorization = new StaffProductMethodAuthorization(currentness, introspection);

        // When・Then
        Assertions.assertThat(authorization.canReadTaxRate()).isTrue();
        Assertions.assertThat(authorization.canReadTaxClassification()).isFalse();
        Assertions.assertThat(authorization.canReadBrand()).isFalse();
        Assertions.assertThat(authorization.canReadProduct()).isFalse();
        Assertions.assertThat(authorization.canReadCategory()).isFalse();
        Assertions.assertThat(authorization.canReadCost()).isFalse();
    }
}
