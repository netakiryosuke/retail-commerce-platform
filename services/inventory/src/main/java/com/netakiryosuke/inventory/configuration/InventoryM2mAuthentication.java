package com.netakiryosuke.inventory.configuration;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public final class InventoryM2mAuthentication extends AbstractAuthenticationToken {
    InventoryM2mAuthentication() {
        super(List.of(new SimpleGrantedAuthority("SCOPE_ec.inventory.read")));
        super.setAuthenticated(true);
    }

    @Override
    public String getPrincipal() {
        return "ec-inventory";
    }

    @Override
    public String getCredentials() {
        return "";
    }

    @Override
    public void setAuthenticated(boolean authenticated) {
        if (authenticated) {
            throw new IllegalArgumentException("Cannot promote authentication");
        }
        super.setAuthenticated(false);
    }

    @Override
    public String toString() {
        return "InventoryM2mAuthentication[authenticated=" + isAuthenticated() + "]";
    }
}
