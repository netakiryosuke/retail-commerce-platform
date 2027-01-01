package com.netakiryosuke.member.security;

import com.netakiryosuke.member.security.AuthenticatedIdentityProvider.VerifiedCustomer;
import java.util.Objects;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public final class VerifiedCustomerAuthentication extends JwtAuthenticationToken {
    private final VerifiedCustomer customer;

    VerifiedCustomerAuthentication(JwtAuthenticationToken authentication, VerifiedCustomer customer) {
        super(authentication.getToken(), authentication.getAuthorities(), authentication.getName());
        this.customer = Objects.requireNonNull(customer);
    }

    VerifiedCustomer customer() {
        return customer;
    }

    @Override
    public String toString() {
        return "VerifiedCustomerAuthentication[redacted]";
    }
}
