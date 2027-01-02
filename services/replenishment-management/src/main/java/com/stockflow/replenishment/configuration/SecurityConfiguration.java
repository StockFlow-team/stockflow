package com.stockflow.replenishment.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockflow.replenishment.adapter.in.rest.ApiError;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import java.io.IOException;

@Configuration
@SecurityScheme(
        name = "bearerAuth",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT"
)
public class SecurityConfiguration {

    @Bean
    public SecurityFilterChain replenishmentSecurity(
            HttpSecurity http,
            ObjectMapper objectMapper
    ) throws Exception {

        http
                .csrf(AbstractHttpConfigurer::disable)

                .sessionManagement(session -> session
                        .sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        ))

                .authorizeHttpRequests(auth -> auth

                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/v3/api-docs/**"
                        ).permitAll()

                        // Only the local stack exposes this endpoint. Everywhere else it does not exist.
                        .requestMatchers(
                                HttpMethod.GET,
                                "/actuator/prometheus"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/replenishment/settings",
                                "/api/v1/replenishment/targets",
                                "/api/v1/replenishment/suggestions",
                                "/api/v1/replenishment/suggestions/*"
                        ).hasAuthority("SCOPE_replenishment.read")

                        .requestMatchers(
                                HttpMethod.PUT,
                                "/api/v1/replenishment/settings",
                                "/api/v1/replenishment/targets/*"
                        ).hasAuthority("SCOPE_replenishment.write")

                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/replenishment/targets/*"
                        ).hasAuthority("SCOPE_replenishment.write")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/replenishment/suggestions/*/accept",
                                "/api/v1/replenishment/suggestions/*/dismiss"
                        ).hasAuthority("SCOPE_replenishment.write")

                        .anyRequest().denyAll()
                )

                .exceptionHandling(errors -> errors

                        .authenticationEntryPoint(
                                (request, response, exception) ->
                                        writeError(
                                                objectMapper,
                                                request,
                                                response,
                                                401,
                                                "UNAUTHENTICATED",
                                                "A valid bearer token is required"
                                        )
                        )

                        .accessDeniedHandler(
                                (request, response, exception) ->
                                        writeError(
                                                objectMapper,
                                                request,
                                                response,
                                                403,
                                                "FORBIDDEN",
                                                "The operation is not authorized"
                                        )
                        )
                )

                .oauth2ResourceServer(oauth -> oauth

                        .jwt(Customizer.withDefaults())

                        .authenticationEntryPoint(
                                (request, response, exception) ->
                                        writeError(
                                                objectMapper,
                                                request,
                                                response,
                                                401,
                                                "UNAUTHENTICATED",
                                                "A valid bearer token is required"
                                        )
                        )

                        .accessDeniedHandler(
                                (request, response, exception) ->
                                        writeError(
                                                objectMapper,
                                                request,
                                                response,
                                                403,
                                                "FORBIDDEN",
                                                "The operation is not authorized"
                                        )
                        )
                );

        return http.build();
    }

    private static void writeError(
            ObjectMapper mapper,
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            String code,
            String description
    ) throws IOException {

        response.setStatus(status);
        response.setContentType(
                MediaType.APPLICATION_JSON_VALUE
        );

        if (status == 401) {
            response.setHeader(
                    "WWW-Authenticate",
                    "Bearer"
            );
        }

        mapper.writeValue(
                response.getOutputStream(),
                ApiError.of(
                        code,
                        description,
                        request
                )
        );
    }
}
