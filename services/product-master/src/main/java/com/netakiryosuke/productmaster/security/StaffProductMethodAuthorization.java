package com.netakiryosuke.productmaster.security;

import com.netakiryosuke.productmaster.application.port.StaffTokenIntrospection;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class StaffProductMethodAuthorization {
    private final ObjectProvider<StaffProductCurrentness> currentness;
    private final ObjectProvider<StaffTokenIntrospection> introspection;

    public StaffProductMethodAuthorization(ObjectProvider<StaffProductCurrentness> currentness,
            ObjectProvider<StaffTokenIntrospection> introspection) {
        this.currentness = currentness;
        this.introspection = introspection;
    }

    public boolean canReadBrand() {
        return matches(StaffProductClaim.BRAND_READ);
    }

    public boolean canReadProduct() {
        return matches(StaffProductClaim.PRODUCT_READ);
    }

    public boolean canReadCategory() {
        return matches(StaffProductClaim.CATEGORY_READ);
    }

    public boolean canReadTaxClassification() {
        return matches(StaffProductClaim.TAX_CLASSIFICATION_READ);
    }

    public boolean canReadTaxRate() {
        return matches(StaffProductClaim.TAX_RATE_READ);
    }

    public boolean canReadCost() {
        return matches(StaffProductClaim.COST_READ);
    }

    private boolean matches(StaffProductClaim requiredRole) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()) {
            return false;
        }
        StaffProductCurrentness checker = currentness.getIfUnique();
        StaffTokenIntrospection introspector = introspection.getIfUnique();
        return checker != null && introspector != null
                && checker.matches(token.getToken().getTokenValue(), requiredRole, introspector::introspect);
    }
}
