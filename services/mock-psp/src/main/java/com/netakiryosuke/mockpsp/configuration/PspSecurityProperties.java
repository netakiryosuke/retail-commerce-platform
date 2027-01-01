package com.netakiryosuke.mockpsp.configuration;

import java.net.URI;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("psp.security")
public record PspSecurityProperties(boolean enabled, String issuer, String jwkSetUri,
        String subject, String merchantId) {
    public PspSecurityProperties {
        if (enabled && (!validEndpoint(issuer) || !issuer.endsWith("/realms/m2m")
                || !validEndpoint(jwkSetUri) || subject == null || subject.isBlank()
                || !validMerchant(merchantId))) {
            throw new IllegalArgumentException("PSP security configuration is invalid");
        }
    }

    @Override
    public String toString() {
        return "PspSecurityProperties[enabled=" + enabled + "]";
    }

    private static boolean validEndpoint(String value) {
        if (value == null) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return (Objects.equals(uri.getScheme(), "https") || (Objects.equals(uri.getScheme(), "http")
                    && (Objects.equals(uri.getHost(), "127.0.0.1") || Objects.equals(uri.getHost(), "[::1]"))))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static boolean validMerchant(String value) {
        return value != null && !value.isBlank() && value.codePointCount(0, value.length()) <= 128
                && value.codePoints().noneMatch(codePoint -> codePoint == 0
                    || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);
    }
}
