package com.netakiryosuke.productmaster.configuration;

import com.netakiryosuke.productmaster.security.CoreCostJwtValidator;
import java.time.Clock;
import java.util.Objects;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class CoreCostMethodAuthorization {
    private final CoreCostJwtValidator validator;

    public CoreCostMethodAuthorization(Environment environment) {
        if (environment.containsProperty("product.security.core-cost.issuer")) {
            CoreCostSecurityProperties properties = CoreCostSecurityProperties.bind(environment);
            this.validator = new CoreCostJwtValidator(properties.issuer(), properties.subjects(), Clock.systemUTC());
        } else {
            this.validator = null;
        }
    }

    public boolean canLookup() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return validator != null && authentication instanceof JwtAuthenticationToken token
                && token.isAuthenticated()
                && token.getAuthorities().stream().anyMatch(authority ->
                        Objects.equals(authority.getAuthority(), "SCOPE_core.cost.read"))
                && !validator.validate(token.getToken()).hasErrors();
    }
}
