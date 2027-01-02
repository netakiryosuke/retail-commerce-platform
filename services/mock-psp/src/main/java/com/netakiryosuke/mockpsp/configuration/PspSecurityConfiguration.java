package com.netakiryosuke.mockpsp.configuration;

import com.nimbusds.jose.JWSObject;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
@EnableConfigurationProperties({PspSecurityProperties.class, PspAuthorizationProperties.class})
class PspSecurityConfiguration {
    @Bean
    PspTokenPolicy pspTokenPolicy(PspSecurityProperties properties, Clock clock) {
        return new PspTokenPolicy(properties, clock);
    }

    @Bean
    JwtDecoder jwtDecoder(PspSecurityProperties properties, PspTokenPolicy policy) {
        if (!properties.enabled()) {
            return token -> {
                throw new BadJwtException("PSP authentication disabled");
            };
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(jwksRestOperations()).build();
        MappedJwtClaimSetConverter defaults = MappedJwtClaimSetConverter.withDefaults(Map.of());
        decoder.setClaimSetConverter(claims -> {
            for (String name : List.of("iss", "azp", "sub", "typ", "scope")) {
                if (!(claims.get(name) instanceof String)) {
                    throw new BadJwtException("Invalid PSP access token claims");
                }
            }
            return defaults.convert(claims);
        });
        decoder.setJwtValidator(policy);
        return token -> {
            Jwt verified = decoder.decode(token);
            if (!validRawClaims(token)) {
                throw new BadJwtException("Invalid PSP access token claims");
            }
            return verified;
        };
    }

    private static boolean validRawClaims(String token) {
        try {
            return PspRawClaims.valid(JWSObject.parse(token).getPayload().toJSONObject());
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

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder decoder,
            PspTokenPolicy policy) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(request -> request.getDispatcherType() == DispatcherType.ERROR
                                && Objects.equals(request.getContextPath() + "/error", request.getRequestURI())).permitAll()
                        .dispatcherTypeMatchers(DispatcherType.ERROR).denyAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/payment-customers/{customerid}/payment-methods/{methodid}")
                        .hasAuthority("SCOPE_psp.method.read")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> unauthorized(response))
                        .accessDeniedHandler((request, response, exception) -> forbidden(response)))
                .oauth2ResourceServer(resource -> resource
                        .authenticationEntryPoint((request, response, exception) -> unauthorized(response))
                        .accessDeniedHandler((request, response, exception) -> forbidden(response))
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(policy::authenticate)))
                .build();
    }

    private static void unauthorized(HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writeProblem(response, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required.");
    }

    private static void forbidden(HttpServletResponse response) throws IOException {
        writeProblem(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "The requested operation is not permitted.");
    }

    private static void writeProblem(HttpServletResponse response, HttpStatus status,
            String code, String detail) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("about:blank"));
        problem.setInstance(URI.create("urn:uuid:" + UUID.randomUUID()));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", UUID.randomUUID().toString());
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        new JacksonJsonHttpMessageConverter().write(problem, MediaType.APPLICATION_PROBLEM_JSON,
                new ServletServerHttpResponse(response));
    }
}
