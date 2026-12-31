package com.netakiryosuke.member.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class MemberSecurityConfiguration {
    @Bean
    SecurityFilterChain memberSecurityFilterChain(HttpSecurity http,
            @Qualifier("customerJwtDecoder") ObjectProvider<JwtDecoder> jwtDecoders)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                reject(request, response, 401, "UNAUTHORIZED"))
                        .accessDeniedHandler((request, response, exception) ->
                                reject(request, response, 403, "FORBIDDEN")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/members/{memberId}").hasAuthority("SCOPE_member.read")
                        .anyRequest().denyAll());
        JwtDecoder decoder = jwtDecoders.getIfAvailable();
        if (decoder != null) {
            http.oauth2ResourceServer(resource -> resource
                    .jwt(jwt -> jwt.decoder(decoder))
                    .authenticationEntryPoint((request, response, exception) ->
                            reject(request, response, 401, "UNAUTHORIZED"))
                    .accessDeniedHandler((request, response, exception) ->
                            reject(request, response, 403, "FORBIDDEN")));
        }
        return http.build();
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, int status, String code)
            throws IOException {
        if (request.getRequestURI().startsWith("/actuator/")) {
            response.setStatus(404);
            return;
        }
        response.setStatus(status);
        if (status == 401) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\",\"correlationId\":\""
                + UUID.randomUUID() + "\"}");
    }
}
