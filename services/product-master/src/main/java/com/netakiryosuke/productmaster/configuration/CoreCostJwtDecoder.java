package com.netakiryosuke.productmaster.configuration;

import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

final class CoreCostJwtDecoder implements JwtDecoder {
    private final JwtDecoder delegate;

    CoreCostJwtDecoder(JwtDecoder delegate) {
        this.delegate = delegate;
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        try {
            return delegate.decode(token);
        } catch (RuntimeException exception) {
            throw new BadJwtException("Invalid M2M access token");
        }
    }
}
