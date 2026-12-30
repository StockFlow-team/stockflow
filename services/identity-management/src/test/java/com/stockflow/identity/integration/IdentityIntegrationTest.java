package com.stockflow.identity.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@ActiveProfiles("local")
@Testcontainers
class IdentityIntegrationTest {
    private static final String BASE = "/api/v1/auth/";
    private static final String SECRET = UUID.randomUUID().toString() + UUID.randomUUID();

    @Container
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-bookworm")
            .withDatabaseName("stockflow_identity")
            .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", database::getJdbcUrl);
        properties.add("spring.datasource.username", database::getUsername);
        properties.add("spring.datasource.password", database::getPassword);
        properties.add("stockflow.security.local-jwt-secret", () -> SECRET);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired JwtDecoder decoder;

    @Test
    void createsAccountOnceAndIssuesTokenForPersistedMembership() throws Exception {
        String email = "alice@example.org";
        String password = UUID.randomUUID().toString();
        var profile = submit("register", registration("  Alice@Example.org ", password), 201);
        assertThat(profile.path("email").asText()).isEqualTo(email);
        assertThat(profile.path("role").asText()).isEqualTo("OWNER");
        assertThat(profile.has("password") || profile.has("passwordHash")).isFalse();
        submit("register", registration(email, password), 409);
        String hash = jdbc.sql("SELECT password_hash FROM users WHERE email = ?")
                .param(email).query(String.class).single();
        assertThat(hash.startsWith("$argon2id$") && encoder.matches(password, hash)).isTrue();

        var credentials = Map.of("email", email, "password", password);
        var login = submit("login", credentials, 200);
        assertThat(login.path("tokenType").asText()).isEqualTo("Bearer");
        assertThat(login.path("expiresIn").asLong()).isEqualTo(3600);
        String token = login.path("accessToken").asText();
        var jwt = decoder.decode(token);
        assertThat(jwt.getSubject()).isEqualTo(profile.path("userId").asText());
        assertThat(jwt.getClaimAsString("tenant_id")).isEqualTo(profile.path("tenantId").asText());
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("catalog.read catalog.write inventory.read inventory.write expiration.read expiration.write monitoring.read monitoring.write alerts.read alerts.write notifications.read notifications.write replenishment.read replenishment.write");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("stockflow-local");
        assertThat(jwt.getAudience()).containsExactly("stockflow-local");
        assertThat(jwt.getHeaders().get("alg")).isEqualTo("HS256");
        assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plusSeconds(3600));
        var me = mvc.perform(get(BASE + "me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readTree(me.getContentAsByteArray())).isEqualTo(profile);

        UUID user = UUID.fromString(jwt.getSubject());
        jdbc.sql("UPDATE tenant_memberships SET role = 'VIEWER' WHERE user_id = ?").param(user).update();
        var viewer = decoder.decode(submit("login", credentials, 200).path("accessToken").asText());
        assertThat(viewer.getClaimAsString("scope")).isEqualTo("catalog.read inventory.read expiration.read monitoring.read alerts.read notifications.read replenishment.read");

        jdbc.sql("UPDATE users SET status = 'DISABLED' WHERE id = ?").param(user).update();
        submit("login", credentials, 401);
        jdbc.sql("UPDATE users SET status = 'ACTIVE' WHERE id = ?").param(user).update();
        jdbc.sql("UPDATE tenant_memberships SET status = 'DISABLED' WHERE user_id = ?").param(user).update();
        submit("login", credentials, 401);
        mvc.perform(get(BASE + "me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refusesPrivilegeInjectionInvalidInputAndOversizedBodies() throws Exception {
        var request = json.valueToTree(registration("test@example.org", UUID.randomUUID().toString()));
        for (String name : new String[] {"tenantId", "tenant_id", "role", "scope", "admin"}) {
            var edited = (com.fasterxml.jackson.databind.node.ObjectNode) request.deepCopy();
            edited.put(name, "unexpected");
            submit("register", edited, 400);
        }
        submit("register", registration("test@example.org", "x"), 400);
        submit("register", registration("invalid", UUID.randomUUID().toString()), 400);
        submit("register", registration("test@example.org", "x".repeat(9000)), 413);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = 'test@example.org'")
                .query(Integer.class).single()).isZero();
    }

    @Test
    void genericAuthenticationFailuresAreLimitedAndBearerIsRequired() throws Exception {
        String password = UUID.randomUUID().toString();
        String email = "bob@example.org";
        submit("register", registration(email, password), 201);
        var wrong = Map.of("email", email, "password", UUID.randomUUID().toString());
        var unknown = submit("login", Map.of("email", "unknown@example.org", "password", password), 401);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(submit("login", wrong, 401)).isEqualTo(unknown);
        }
        submit("login", wrong, 429);
        mvc.perform(get(BASE + "me")).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "me").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }

    private Map<String, String> registration(String email, String password) {
        return Map.of("displayName", "Test user", "email", email, "password", password);
    }

    private JsonNode submit(String action, Object body, int expected) throws Exception {
        var response = mvc.perform(post(BASE + action).contentType("application/json")
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }
}
