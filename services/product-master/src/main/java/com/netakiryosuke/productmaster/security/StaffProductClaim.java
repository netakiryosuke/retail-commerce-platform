package com.netakiryosuke.productmaster.security;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.security.oauth2.jwt.Jwt;

enum StaffProductClaim {
    COST_READ("product.cost.read"),
    COST_WRITE("product.cost.write"),
    BRAND_READ("product.brand.read"),
    BRAND_WRITE("product.brand.write"),
    PRODUCT_WRITE("product.write"),
    CATEGORY_WRITE("product.category.write"),
    TAX_RATE_WRITE("tax.rate.write");

    private final String role;

    StaffProductClaim(String role) {
        this.role = role;
    }

    boolean matches(Jwt signedAccessToken, URI trustedIssuer) {
        return matchesClaims(signedAccessToken.getClaims(), trustedIssuer);
    }

    boolean matchesClaims(Map<String, Object> claims, URI trustedIssuer) {
        return Objects.equals(trustedIssuer.getRawPath(), "/realms/staff")
                && Objects.equals(trustedIssuer.toASCIIString(), claims.get("iss"))
                && Objects.equals(claims.get("typ"), "Bearer")
                && Objects.equals(claims.get("azp"), "admin")
                && claims.get("sub") instanceof String subject && !subject.isBlank()
                && List.of("product-api").equals(claims.get("aud"))
                && matchesRole(claims);
    }

    boolean matchesRole(Map<String, Object> claims) {
        return claims.get("resource_access") instanceof Map<?, ?> resources
                && resources.get("product-api") instanceof Map<?, ?> product
                && product.get("roles") instanceof List<?> roles
                && roles.stream().allMatch(value -> value instanceof String name && !name.isBlank())
                && roles.contains(role);
    }
}
