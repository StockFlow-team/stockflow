package com.stockflow.identity.configuration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockflow.identity.application.port.in.IdentityUseCase.AccessToken;
import com.stockflow.identity.application.port.out.TokenIssuer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Configuration
@Profile({"local & !qa & !production", "qa & !local & !production"})
public class JwtConfiguration {
    record Realm(String issuer, SecretKey key) {}

    @Bean
    @Profile("local")
    Realm localRealm(@Value("${stockflow.security.local-jwt-secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32 || secret.isBlank() || secret.startsWith("replace_")) {
            throw new IllegalStateException("A local signing secret of at least 32 bytes is required");
        }
        return new Realm("stockflow-local", new SecretKeySpec(bytes, "HmacSHA256"));
    }

    @Bean
    @Profile("qa")
    Realm qaRealm(@Value("${IDENTITY_QA_JWT_KEY}") String encodedKey) {
        byte[] bytes = Base64.getDecoder().decode(encodedKey);
        if (bytes.length < 32) {
            throw new IllegalStateException("QA signing key must contain at least 32 bytes");
        }
        return new Realm("stockflow-qa", new SecretKeySpec(bytes, "HmacSHA256"));
    }

    @Bean
    TokenIssuer tokenIssuer(Realm realm, @Value("${stockflow.security.lifetime-minutes}") int minutes) {
        if (minutes < 1 || minutes > 60) {
            throw new IllegalArgumentException("Token lifetime must be between 1 and 60 minutes");
        }
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(realm.key()));
        var header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        long lifetime = minutes * 60L;

        return identity -> {
            Instant issued = Instant.now();
            var claims = JwtClaimsSet.builder()
                    .issuer(realm.issuer())
                    .audience(List.of(realm.issuer()))
                    .subject(identity.user().id().toString())
                    .id(UUID.randomUUID().toString())
                    .claim("tenant_id", identity.membership().tenantId().toString())
                    .claim("scope", identity.membership().role().scope())
                    .issuedAt(issued)
                    .expiresAt(issued.plusSeconds(lifetime))
                    .build();
            Jwt jwt = encoder.encode(JwtEncoderParameters.from(header, claims));
            return new AccessToken(jwt.getTokenValue(), "Bearer", lifetime);
        };
    }

    @Bean
    JwtDecoder jwtDecoder(Realm realm) {
        var decoder = NimbusJwtDecoder.withSecretKey(realm.key()).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> claims = jwt -> {
            Instant now = Instant.now();
            if (isUuid(jwt.getClaims().get("sub"))
                    && isUuid(jwt.getClaims().get("tenant_id"))
                    && jwt.getAudience() != null && jwt.getAudience().contains(realm.issuer())
                    && jwt.getClaims().get("scope") instanceof String scope && !scope.isBlank()
                    && jwt.getIssuedAt() != null && !jwt.getIssuedAt().isAfter(now)
                    && jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(now)
                    && !jwt.getExpiresAt().isAfter(jwt.getIssuedAt().plusSeconds(3600))) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(realm.issuer()), claims));
        return decoder;
    }

    private static boolean isUuid(Object claim) {
        if (!(claim instanceof String text)) return false;
        try {
            return UUID.fromString(text).toString().equalsIgnoreCase(text);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
