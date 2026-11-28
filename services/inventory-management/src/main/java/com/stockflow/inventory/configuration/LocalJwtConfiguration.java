
package com.stockflow.inventory.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

@Configuration
@Profile("local")
public class LocalJwtConfiguration {

    @Bean
    public JwtDecoder localJwtDecoder(
            @Value("${stockflow.security.local-jwt-secret}")
            String secret
    ) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);

        if (key.length < 32) {
            throw new IllegalStateException(
                    "Local JWT secret must contain at least 32 bytes"
            );
        }

        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(
                        new SecretKeySpec(key, "HmacSHA256")
                )
                .macAlgorithm(MacAlgorithm.HS256)
                .build();

        OAuth2TokenValidator<Jwt> issuerValidator =
                JwtValidators.createDefaultWithIssuer(
                        "stockflow-local"
                );

        OAuth2TokenValidator<Jwt> claimsValidator = jwt -> {
            try {
                JwtIdentity.tenantId(jwt);

                boolean validAudience =
                        jwt.getAudience() != null
                        && jwt.getAudience().contains("stockflow-local");

                boolean validSubject =
                        jwt.getSubject() != null
                        && !jwt.getSubject().isBlank();

                boolean validExpiration =
                        jwt.getExpiresAt() != null;

                boolean validScope =
                        jwt.getClaims().get("scope") instanceof String;

                if (validAudience
                        && validSubject
                        && validExpiration
                        && validScope) {
                    return OAuth2TokenValidatorResult.success();
                }

            } catch (IllegalArgumentException exception) {
                // Invalid tenant claim.
            }

            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error(
                            "invalid_token",
                            "Required StockFlow claims are missing or invalid",
                            null
                    )
            );
        };

        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        issuerValidator,
                        claimsValidator
                )
        );

        return decoder;
    }
}
