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
        return canAccess(StaffProductClaim.BRAND_READ);
    }

    public boolean canWriteBrand() {
        return canAccess(StaffProductClaim.BRAND_WRITE);
    }

    public boolean canWriteProduct() {
        return canAccess(StaffProductClaim.PRODUCT_WRITE);
    }

    public boolean canWriteCategory() {
        return canAccess(StaffProductClaim.CATEGORY_WRITE);
    }

    public boolean canWriteTaxRate() {
        return canAccess(StaffProductClaim.TAX_RATE_WRITE);
    }

    public boolean canWriteCost() {
        return canAccess(StaffProductClaim.COST_WRITE);
    }

    private boolean canAccess(StaffProductClaim role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()) {
            return false;
        }
        StaffProductCurrentness checker = currentness.getIfUnique();
        StaffTokenIntrospection introspector = introspection.getIfUnique();
        return checker != null && introspector != null
                && checker.matches(token.getToken().getTokenValue(), role, introspector::introspect);
    }
}
