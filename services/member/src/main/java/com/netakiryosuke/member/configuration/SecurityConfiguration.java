package com.netakiryosuke.member.configuration;

import com.netakiryosuke.member.presentation.MemberProblemDetails;
import com.netakiryosuke.member.security.CustomerCurrentnessFilter;
import com.netakiryosuke.member.security.CustomerJwt;
import com.netakiryosuke.member.security.KeycloakCustomerIdentityProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfiguration {
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain memberSecurityFilterChain(HttpSecurity http,
            @CustomerJwt ObjectProvider<JwtDecoder> jwtDecoders,
            ObjectProvider<KeycloakCustomerIdentityProvider> identityProviders, JsonMapper jsonMapper)
            throws Exception {
        RequestMatcher memberRead = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/members/{memberid}");
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                reject(request, response, HttpStatus.UNAUTHORIZED, jsonMapper))
                        .accessDeniedHandler((request, response, exception) ->
                                reject(request, response, HttpStatus.FORBIDDEN, jsonMapper)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(memberRead).hasAuthority("SCOPE_member.read")
                        .anyRequest().denyAll());
        JwtDecoder decoder = jwtDecoders.getIfAvailable();
        if (decoder != null) {
            http.oauth2ResourceServer(resource -> resource
                    .jwt(jwt -> jwt.decoder(decoder))
                    .authenticationEntryPoint((request, response, exception) ->
                            reject(request, response, HttpStatus.UNAUTHORIZED, jsonMapper))
                    .accessDeniedHandler((request, response, exception) ->
                            reject(request, response, HttpStatus.FORBIDDEN, jsonMapper)));
            http.addFilterAfter(new CustomerCurrentnessFilter(memberRead, identityProviders.getObject(),
                    (request, response, exception) -> reject(request, response, HttpStatus.SERVICE_UNAVAILABLE, jsonMapper)),
                    AuthorizationFilter.class);
        }
        return http.build();
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, HttpStatus status, JsonMapper jsonMapper)
            throws IOException {
        HttpStatus responseStatus = request.getRequestURI().startsWith("/actuator/")
                ? HttpStatus.NOT_FOUND : status;
        response.setStatus(responseStatus.value());
        if (responseStatus == HttpStatus.UNAUTHORIZED) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        jsonMapper.writeValue(response.getOutputStream(), MemberProblemDetails.create(responseStatus));
    }
}
