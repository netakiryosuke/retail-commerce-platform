package com.netakiryosuke.ec.configuration;

import com.netakiryosuke.ec.presentation.FrameworkProblemDetails;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class EcSecurityConfiguration {
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain ecSecurityFilterChain(HttpSecurity http) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(request -> request.getDispatcherType() == DispatcherType.ERROR
                                && Objects.equals(request.getContextPath() + "/error", request.getRequestURI())).permitAll()
                        .dispatcherTypeMatchers(DispatcherType.ERROR).denyAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> reject(response, HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler((request, response, exception) -> reject(response, HttpStatus.FORBIDDEN)))
                .build();
    }

    private static void reject(HttpServletResponse response, HttpStatus status) throws IOException {
        ResponseEntity<ProblemDetail> problem = FrameworkProblemDetails.response(status, HttpHeaders.EMPTY);
        response.setStatus(status.value());
        ServletServerHttpResponse servletResponse = new ServletServerHttpResponse(response);
        servletResponse.getHeaders().putAll(problem.getHeaders());
        new JacksonJsonHttpMessageConverter().write(problem.getBody(), MediaType.APPLICATION_PROBLEM_JSON, servletResponse);
    }
}
