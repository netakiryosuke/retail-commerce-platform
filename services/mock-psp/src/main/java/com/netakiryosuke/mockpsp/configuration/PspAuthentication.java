package com.netakiryosuke.mockpsp.configuration;

import java.util.Collection;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

public final class PspAuthentication extends AbstractAuthenticationToken {
    private final String merchantId;

    PspAuthentication(String merchantId, Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.merchantId = merchantId;
        super.setAuthenticated(true);
    }

    @Override
    public String getPrincipal() {
        return merchantId;
    }

    @Override
    public String getCredentials() {
        return "";
    }

    @Override
    public String toString() {
        return "PspAuthentication[authenticated=" + isAuthenticated() + "]";
    }

    @Override
    public void setAuthenticated(boolean authenticated) {
        if (authenticated) {
            throw new IllegalArgumentException("Cannot promote authentication");
        }
        super.setAuthenticated(false);
    }
}
