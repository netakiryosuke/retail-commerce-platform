package com.netakiryosuke.point.security;

import java.util.Objects;
import java.util.UUID;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public final class PointHistoryAuthentication extends JwtAuthenticationToken {
    private final UUID memberId;
    private final boolean staff;

    PointHistoryAuthentication(JwtAuthenticationToken authentication, UUID memberId, boolean staff) {
        super(authentication.getToken(), authentication.getAuthorities(), authentication.getName());
        this.memberId = Objects.requireNonNull(memberId);
        this.staff = staff;
    }

    public UUID memberId() {
        return memberId;
    }

    public boolean staff() {
        return staff;
    }

    @Override
    public String toString() {
        return "PointHistoryAuthentication[redacted]";
    }
}
