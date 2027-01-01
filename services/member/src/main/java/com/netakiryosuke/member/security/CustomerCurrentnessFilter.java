package com.netakiryosuke.member.security;

import com.netakiryosuke.member.security.AuthenticatedIdentityProvider.VerifiedCustomer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

public final class CustomerCurrentnessFilter extends OncePerRequestFilter {
    private static final Pattern CANONICAL_UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final RequestMatcher memberRead;
    private final KeycloakCustomerIdentityProvider identityProvider;
    private final AuthenticationFailureHandler unavailableHandler;

    public CustomerCurrentnessFilter(RequestMatcher memberRead, KeycloakCustomerIdentityProvider identityProvider,
            AuthenticationFailureHandler unavailableHandler) {
        this.memberRead = memberRead;
        this.identityProvider = identityProvider;
        this.unavailableHandler = unavailableHandler;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        RequestMatcher.MatchResult match = memberRead.matcher(request);
        return !match.isMatch() || !CANONICAL_UUID.matcher(match.getVariables().getOrDefault("memberid", "")).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContext previous = SecurityContextHolder.getContext();
        Authentication authentication = previous.getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication) || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("認証主体を確認できません");
        }

        VerifiedCustomer customer;
        try {
            customer = identityProvider.verify(jwtAuthentication);
        } catch (IdentityUnavailableException exception) {
            unavailableHandler.onAuthenticationFailure(request, response,
                    new AuthenticationServiceException("Customer identity unavailable", exception));
            return;
        }

        SecurityContext current = SecurityContextHolder.createEmptyContext();
        current.setAuthentication(new VerifiedCustomerAuthentication(jwtAuthentication, customer));
        SecurityContextHolder.setContext(current);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
