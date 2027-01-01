package com.netakiryosuke.inventory.configuration;

import java.net.URI;
import java.util.Objects;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

@ConfigurationProperties("inventory.security.ec-m2m")
public record InventoryM2mSecurityProperties(boolean enabled, String issuer, Set<String> subjects) {
    public InventoryM2mSecurityProperties {
        if (enabled && !validIssuer(issuer)) {
            throw new IllegalArgumentException("Inventory M2M issuer configuration is invalid");
        }
        if (subjects != null && subjects.stream().anyMatch(subject -> subject == null || subject.isBlank()
                || subject.codePoints().anyMatch(codePoint -> Character.isISOControl(codePoint)
                        || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE))) {
            throw new IllegalArgumentException("Inventory M2M allowlist configuration is invalid");
        }
        subjects = subjects == null ? Set.of() : Set.copyOf(subjects);
    }

    static InventoryM2mSecurityProperties bind(Environment environment) {
        try {
            return Binder.get(environment).bind("inventory.security.ec-m2m",
                    Bindable.of(InventoryM2mSecurityProperties.class))
                    .orElseGet(() -> new InventoryM2mSecurityProperties(false, null, Set.of()));
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Inventory M2M security configuration is invalid");
        }
    }

    URI jwkSetUri() {
        return URI.create(issuer + "/protocol/openid-connect/certs");
    }

    private static boolean validIssuer(String value) {
        if (value == null) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return (Objects.equals(uri.getScheme(), "https") || (Objects.equals(uri.getScheme(), "http")
                    && Objects.equals(uri.getHost(), "127.0.0.1")))
                    && uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null
                    && uri.getFragment() == null && Objects.equals(uri.getRawPath(), "/realms/m2m")
                    && Objects.equals(uri.toASCIIString(), value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    @Override
    public String toString() {
        return "InventoryM2mSecurityProperties[enabled=" + enabled + "]";
    }
}
