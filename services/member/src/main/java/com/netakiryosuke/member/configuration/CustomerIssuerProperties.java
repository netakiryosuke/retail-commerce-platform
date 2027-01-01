package com.netakiryosuke.member.configuration;

import java.net.URI;
import java.util.Objects;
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
            // 不正な設定値に資格情報が含まれる可能性があるためcauseを引き継がない。
            throw new IllegalArgumentException("顧客issuerの設定が不正です");
        }
        boolean loopback = Objects.equals(uri.getHost(), "localhost") || Objects.equals(uri.getHost(), "127.0.0.1");
        if (!(Objects.equals(uri.getScheme(), "https") || (loopback && Objects.equals(uri.getScheme(), "http")))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !Objects.equals(uri.getRawPath(), "/realms/customer")
                || !Objects.equals(uri.toASCIIString(), issuer)) {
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
