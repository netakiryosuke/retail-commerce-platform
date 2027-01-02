package com.netakiryosuke.productmaster.configuration;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import com.netakiryosuke.productmaster.security.StaffProductJwtDecoder;
import java.io.IOException;
import java.net.URI;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class SecurityConfiguration {
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @Order(2)
    SecurityFilterChain productSecurityFilterChain(HttpSecurity http, ObjectProvider<CoreCostJwtDecoder> coreCostJwtDecoders,
            JsonMapper jsonMapper) throws Exception {
        configureCommon(http, jsonMapper);
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers(request -> request.getDispatcherType() == DispatcherType.ERROR
                        && Objects.equals(request.getContextPath() + "/error", request.getRequestURI())).permitAll()
                .dispatcherTypeMatchers(DispatcherType.ERROR).denyAll()
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                .anyRequest().denyAll());
        CoreCostJwtDecoder decoder = coreCostJwtDecoders.getIfAvailable();
        if (decoder != null) {
            configureJwt(http, decoder, jsonMapper);
        }
        return http.build();
    }

    @Bean
    @Order(1)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain staffBrandSecurityFilterChain(HttpSecurity http,
            ObjectProvider<StaffProductJwtDecoder> staffDecoders, JsonMapper jsonMapper) throws Exception {
        http.securityMatcher(new OrRequestMatcher(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/brands"),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/brands/{brandid}")));
        configureCommon(http, jsonMapper);
        StaffProductJwtDecoder decoder = staffDecoders.getIfUnique();
        if (decoder == null) {
            http.authorizeHttpRequests(auth -> auth.anyRequest().denyAll());
        } else {
            http.authorizeHttpRequests(auth -> auth.dispatcherTypeMatchers(DispatcherType.ERROR).denyAll().anyRequest().authenticated());
            configureJwt(http, decoder, jsonMapper);
        }
        return http.build();
    }

    private void configureCommon(HttpSecurity http, JsonMapper jsonMapper) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                reject(response, HttpStatus.UNAUTHORIZED, jsonMapper))
                        .accessDeniedHandler((request, response, exception) ->
                                reject(response, HttpStatus.FORBIDDEN, jsonMapper)));
    }

    private void configureJwt(HttpSecurity http, JwtDecoder decoder,
            JsonMapper jsonMapper) throws Exception {
        http.oauth2ResourceServer(resource -> resource
                .jwt(jwt -> jwt.decoder(decoder))
                .authenticationEntryPoint((request, response, exception) ->
                        reject(response, HttpStatus.UNAUTHORIZED, jsonMapper))
                .accessDeniedHandler((request, response, exception) ->
                        reject(response, HttpStatus.FORBIDDEN, jsonMapper)));
    }

    private void reject(HttpServletResponse response, HttpStatus status, JsonMapper jsonMapper) throws IOException {
        response.setStatus(status.value());
        if (status == HttpStatus.UNAUTHORIZED) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, status == HttpStatus.UNAUTHORIZED
                ? "Authentication is required." : "The requested operation is not permitted.");
        problem.setType(URI.create("about:blank"));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create("urn:uuid:" + UUID.randomUUID()));
        problem.setProperty("code", status.name());
        problem.setProperty("correlationId", UUID.randomUUID().toString());
        jsonMapper.writeValue(response.getOutputStream(), problem);
    }
}
