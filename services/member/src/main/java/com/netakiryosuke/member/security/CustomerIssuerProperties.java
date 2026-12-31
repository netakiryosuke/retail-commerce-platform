package com.netakiryosuke.member.security;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "member.security.customer")
public record CustomerIssuerProperties(String issuer) {
    public CustomerIssuerProperties {
        if (issuer == null || issuer.length() > 255) {
            throw new IllegalArgumentException("顧客issuerの設定が必要です");
        }
        URI uri;
        try {
            uri = URI.create(issuer);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("顧客issuerの設定が不正です");
        }
        boolean loopback = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        if (!("https".equals(uri.getScheme()) || (loopback && "http".equals(uri.getScheme())))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !"/realms/customer".equals(uri.getRawPath())
                || !uri.toASCIIString().equals(issuer)) {
            throw new IllegalArgumentException("顧客issuerの設定が不正です");
        }
    }

    URI jwkSetUri() {
        return URI.create(issuer + "/protocol/openid-connect/certs");
    }

    URI userInfoUri() {
        return URI.create(issuer + "/protocol/openid-connect/userinfo");
    }
}
