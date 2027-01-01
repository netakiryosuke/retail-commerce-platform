package com.netakiryosuke.inventory.configuration;

import com.nimbusds.jose.JWSObject;
import java.io.IOException;
import java.net.http.HttpClient;
import java.text.ParseException;
import java.time.Duration;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
final class InventoryM2mJwtDecoder implements JwtDecoder {
    private final NimbusJwtDecoder delegate;
    private final String issuer;

    InventoryM2mJwtDecoder(InventoryM2mTokenPolicy policy) {
        InventoryM2mSecurityProperties properties = policy.properties();
        issuer = properties.issuer();
        if (!properties.enabled()) {
            delegate = null;
        } else {
            delegate = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri().toString())
                    .jwsAlgorithm(SignatureAlgorithm.RS256)
                    .restOperations(jwksRestOperations()).build();
            delegate.setJwtValidator(policy);
        }
    }

    @Override
    public Jwt decode(String token) {
        if (delegate == null) {
            throw new BadJwtException("Inventory authentication disabled");
        }
        try {
            Jwt verified = delegate.decode(token);
            if (validRawClaims(token)) {
                return verified;
            }
        } catch (RuntimeException exception) {
            throw new BadJwtException("Invalid inventory M2M access token");
        }
        throw new BadJwtException("Invalid inventory M2M access token");
    }

    private boolean validRawClaims(String token) {
        try {
            return InventoryM2mRawClaims.valid(JWSObject.parse(token).getPayload().toJSONObject(), issuer);
        } catch (ParseException exception) {
            return false;
        }
    }

    private static RestTemplate jwksRestOperations() {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(3));
        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.getInterceptors().add((request, body, execution) -> {
            ClientHttpResponse response = execution.execute(request, body);
            if (!response.getStatusCode().is2xxSuccessful()) {
                response.close();
                throw new IOException("JWKS request failed");
            }
            return response;
        });
        return restTemplate;
    }
}
