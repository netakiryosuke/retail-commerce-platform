package com.netakiryosuke.productmaster.configuration;

import java.net.URI;
import java.util.Objects;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

@ConfigurationProperties(prefix = "product.security.core-cost")
public record CoreCostSecurityProperties(String issuer, Set<String> subjects) {
    public CoreCostSecurityProperties {
        URI uri;
        try {
            uri = URI.create(issuer);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("M2M issuerの設定が不正です");
        }
        boolean loopback = Objects.equals(uri.getHost(), "localhost") || Objects.equals(uri.getHost(), "127.0.0.1");
        if (!(Objects.equals(uri.getScheme(), "https") || (loopback && Objects.equals(uri.getScheme(), "http")))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !Objects.equals(uri.getRawPath(), "/realms/m2m")
                || !Objects.equals(uri.toASCIIString(), issuer)) {
            throw new IllegalArgumentException("M2M issuerの設定が不正です");
        }
        if (subjects != null && subjects.stream().anyMatch(subject -> subject == null || subject.isBlank()
                || subject.codePoints().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("M2M allowlistの設定が不正です");
        }
        subjects = subjects == null ? Set.of() : Set.copyOf(subjects);
    }

    static CoreCostSecurityProperties bind(Environment environment) {
        try {
            return Binder.get(environment).bind("product.security.core-cost",
                    Bindable.of(CoreCostSecurityProperties.class)).get();
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("M2M認証設定が不正です");
        }
    }

    @Override
    public String toString() {
        return "CoreCostSecurityProperties[redacted]";
    }

    URI jwkSetUri() {
        return URI.create(issuer + "/protocol/openid-connect/certs");
    }
}
