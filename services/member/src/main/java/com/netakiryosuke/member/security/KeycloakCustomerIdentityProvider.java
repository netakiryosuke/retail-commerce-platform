package com.netakiryosuke.member.security;

import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import java.net.URI;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

public final class KeycloakCustomerIdentityProvider implements AuthenticatedIdentityProvider {
    private final String expectedIssuer;
    private final URI userInfoUri;
    private final RestClient restClient;

    public KeycloakCustomerIdentityProvider(String expectedIssuer, URI userInfoUri, RestClient restClient) {
        this.expectedIssuer = expectedIssuer;
        this.userInfoUri = userInfoUri;
        this.restClient = restClient;
    }

    @Override
    public VerifiedCustomer current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof VerifiedCustomerAuthentication verified) || !verified.isAuthenticated()) {
            throw new AccessDeniedException("認証主体を確認できません");
        }
        return verified.customer();
    }

    public VerifiedCustomer verify(JwtAuthenticationToken jwtAuthentication) {
        if (!jwtAuthentication.isAuthenticated()) {
            throw new AccessDeniedException("認証主体を確認できません");
        }
        String issuer = jwtAuthentication.getToken().getClaimAsString("iss");
        String subject = jwtAuthentication.getToken().getSubject();
        if (!Objects.equals(expectedIssuer, issuer) || subject == null || subject.isBlank()) {
            throw new AccessDeniedException("認証主体を確認できません");
        }

        JsonNode response;
        try {
            response = restClient.get()
                    .uri(userInfoUri)
                    .headers(headers -> headers.setBearerAuth(jwtAuthentication.getToken().getTokenValue()))
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, userInfo) -> {
                        int status = userInfo.getStatusCode().value();
                        if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
                            throw new AccessDeniedException("認証主体の現在資格を確認できません");
                        }
                        if (status != HttpStatus.OK.value()) {
                            throw new IdentityUnavailableException();
                        }
                        return userInfo.bodyTo(JsonNode.class);
                    });
        } catch (RestClientException exception) {
            // IdP応答や認証情報が例外のcauseに含まれる可能性があるため引き継がない。
            throw new IdentityUnavailableException();
        }
        if (response == null || !response.isObject() || !response.path("sub").isString()
                || !Objects.equals(subject, response.path("sub").asString())
                || !response.path("email_verified").isBoolean()) {
            throw new IdentityUnavailableException();
        }
        if (!response.path("email_verified").asBoolean()) {
            throw new AccessDeniedException("メール確認が必要です");
        }
        if (!response.path("email").isString() || response.path("email").asString().isBlank()) {
            throw new IdentityUnavailableException();
        }
        try {
            return new VerifiedCustomer(new AuthenticatedIdentity(issuer, subject),
                    new VerifiedEmail(response.path("email").asString()));
        } catch (IllegalArgumentException exception) {
            // メール値や認証主体を例外のcauseに含めない。
            throw new IdentityUnavailableException();
        }
    }
}
