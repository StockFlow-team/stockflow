package com.stockflow.notification.configuration;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QaJwtConfigurationTest {

    private final byte[] key = new SecureRandom().generateSeed(32);
    private final JwtDecoder decoder = new JwtConfiguration()
            .qaJwtDecoder(Base64.getEncoder().encodeToString(key));

    @Test
    void selectsTheQaDecoderWithoutLocalCredentials() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(JwtConfiguration.class)
                .withPropertyValues("spring.profiles.active=qa",
                        "NOTIFICATION_QA_JWT_KEY=" + Base64.getEncoder().encodeToString(key),
                        // Asking for less does not weaken the QA profile.
                        "NOTIFICATION_SMTP_STARTTLS=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(JwtDecoder.class)
                            .hasBean("qaJwtDecoder").doesNotHaveBean("localJwtDecoder");
                    var env = context.getEnvironment();
                    assertThat(env.getProperty("server.ssl.bundle")).isEqualTo("notification");
                    assertThat(env.getProperty("spring.flyway.enabled", Boolean.class)).isTrue();
                    assertThat(env.getProperty("spring.flyway.user"))
                            .isNotEqualTo(env.getProperty("spring.datasource.username"));
                    assertThat(env.getProperty("spring.mail.properties[mail.smtp.starttls.required]", Boolean.class))
                            .isTrue();
                });
    }

    @Test
    void keepsTheLocalDecoderIndependentOfQa() {
        new ApplicationContextRunner()
                .withUserConfiguration(JwtConfiguration.class)
                .withPropertyValues("spring.profiles.active=local",
                        "stockflow.security.local-jwt-secret=" + Base64.getEncoder().encodeToString(key))
                .run(context -> assertThat(context).hasSingleBean(JwtDecoder.class)
                        .hasBean("localJwtDecoder").doesNotHaveBean("qaJwtDecoder"));
    }

    @Test
    void requiresAnIndependentQaKeyAndClaims() throws Exception {
        String tenant = UUID.randomUUID().toString();
        String qa = "stockflow-qa";
        assertThat(decoder.decode(token(qa, qa, tenant)).getSubject()).isEqualTo("probe");
        assertThatThrownBy(() -> decoder.decode(token("stockflow-local", qa, tenant)))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(token(qa, "stockflow-local", tenant)))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(token(qa, qa, "invalid")))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> new JwtConfiguration().qaJwtDecoder(""))
                .isInstanceOf(IllegalStateException.class);
    }

    private String token(String issuer, String audience, String tenant) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),
                new JWTClaimsSet.Builder()
                        .issuer(issuer)
                        .audience(audience)
                        .subject("probe")
                        .expirationTime(Date.from(Instant.now().plusSeconds(90)))
                        .claim("tenant_id", tenant)
                        .claim("scope", "notifications.read notifications.write")
                        .build());
        jwt.sign(new MACSigner(key));
        return jwt.serialize();
    }
}
