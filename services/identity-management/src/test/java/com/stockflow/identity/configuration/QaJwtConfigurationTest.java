package com.stockflow.identity.configuration;

import com.stockflow.identity.application.port.out.TokenIssuer;
import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class QaJwtConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(JwtConfiguration.class)
            .withPropertyValues("spring.profiles.active=qa", "stockflow.security.lifetime-minutes=60");

    @Test
    void issuesTokensForTheSharedQaRealm() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        context.withPropertyValues("IDENTITY_QA_JWT_KEY=" + Base64.getEncoder().encodeToString(key))
                .run(application -> {
                    var owner = Identity.register(new Email("owner@example.org"), "Owner");
                    var token = application.getBean(TokenIssuer.class).issue(owner);
                    var consumer = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256"))
                            .macAlgorithm(MacAlgorithm.HS256).build();
                    consumer.setJwtValidator(JwtValidators.createDefaultWithIssuer("stockflow-qa"));
                    var jwt = consumer.decode(token.accessToken());
                    assertThat(jwt.getAudience()).containsExactly("stockflow-qa");
                    assertThat(jwt.getSubject()).isEqualTo(owner.user().id().toString());
                    assertThat(jwt.getClaimAsString("tenant_id")).isEqualTo(owner.membership().tenantId().toString());
                    assertThat(jwt.getClaimAsString("scope")).isEqualTo(owner.membership().role().scope());
                    assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plusSeconds(3600));
                    assertThat(application.getBean(JwtDecoder.class).decode(token.accessToken()).getId())
                            .isEqualTo(jwt.getId());
                });
    }

    @Test
    void cannotFallBackToLocalSecret() {
        context.withPropertyValues("stockflow.security.local-jwt-secret=" + java.util.UUID.randomUUID())
                .run(application -> assertThat(application).hasFailed());
    }
}
