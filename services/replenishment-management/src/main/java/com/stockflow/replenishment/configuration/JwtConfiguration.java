package com.stockflow.replenishment.configuration;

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
import java.util.Base64;

@Configuration
public class JwtConfiguration {

    @Bean
    @Profile("local & !qa")
    public JwtDecoder localJwtDecoder(
            @Value("${stockflow.security.local-jwt-secret}")
            String secret
    ) {
        return decoder(secret.getBytes(StandardCharsets.UTF_8), "stockflow-local");
    }

    @Bean
    @Profile("qa & !local")
    public JwtDecoder qaJwtDecoder(@Value("${REPLENISHMENT_QA_JWT_KEY}") String encodedKey) {
        return decoder(Base64.getDecoder().decode(encodedKey), "stockflow-qa");
    }

    private JwtDecoder decoder(byte[] key, String realm) {
        if (key.length < 32) {
            throw new IllegalStateException(
                    "JWT secret must contain at least 32 bytes"
            );
        }

        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(
                        new SecretKeySpec(key, "HmacSHA256")
                )
                .macAlgorithm(MacAlgorithm.HS256)
                .build();

        OAuth2TokenValidator<Jwt> issuerValidator =
                JwtValidators.createDefaultWithIssuer(realm);

        OAuth2TokenValidator<Jwt> claimsValidator = jwt -> {
            try {
                JwtIdentity.tenantId(jwt);

                boolean validAudience =
                        jwt.getAudience() != null
                        && jwt.getAudience().contains(realm);

                boolean validSubject =
                        jwt.getSubject() != null
                        && !jwt.getSubject().isBlank();

                boolean validReplenishment =
                        jwt.getExpiresAt() != null;

                boolean validScope =
                        jwt.getClaims().get("scope") instanceof String;

                if (validAudience
                        && validSubject
                        && validReplenishment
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
