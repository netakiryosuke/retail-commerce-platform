package com.netakiryosuke.member.security;

import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

final class KeycloakCustomerIdentityProvider implements AuthenticatedIdentityProvider {
    private final CustomerIssuerProperties properties;
    private final RestClient restClient;

    KeycloakCustomerIdentityProvider(CustomerIssuerProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public VerifiedCustomer current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication) || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("認証主体を確認できません");
        }
        String issuer = jwtAuthentication.getToken().getClaimAsString("iss");
        String subject = jwtAuthentication.getToken().getSubject();
        if (!properties.issuer().equals(issuer) || subject == null || subject.isBlank()) {
            throw new AccessDeniedException("認証主体を確認できません");
        }

        JsonNode response;
        try {
            ResponseEntity<JsonNode> userInfo = restClient.get()
                    .uri(properties.userInfoUri())
                    .headers(headers -> headers.setBearerAuth(jwtAuthentication.getToken().getTokenValue()))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .toEntity(JsonNode.class);
            if (userInfo.getStatusCode() != HttpStatus.OK) {
                throw new IdentityUnavailableException();
            }
            response = userInfo.getBody();
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode() == HttpStatus.UNAUTHORIZED
                    || exception.getStatusCode() == HttpStatus.FORBIDDEN) {
                throw new AccessDeniedException("認証主体の現在資格を確認できません");
            }
            throw new IdentityUnavailableException();
        } catch (RestClientException exception) {
            throw new IdentityUnavailableException();
        }
        if (response == null || !response.isObject() || !response.path("sub").isString()
                || !subject.equals(response.path("sub").asString())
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
            throw new IdentityUnavailableException();
        }
    }
}
