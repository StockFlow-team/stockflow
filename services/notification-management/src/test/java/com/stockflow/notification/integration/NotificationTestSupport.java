package com.stockflow.notification.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "stockflow.delivery.retry-delays=100ms,200ms,300ms,400ms",
        "stockflow.delivery.requeue-delay=200ms"
})
@ActiveProfiles("local")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Testcontainers
@DirtiesContext
abstract class NotificationTestSupport {
    static final String NOTIFICATIONS = "/api/v1/notifications";
    static final String SETTINGS = NOTIFICATIONS + "/settings";
    static final String READ = "notifications.read";
    static final String WRITE = "notifications.read notifications.write";

    @Container
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-bookworm");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        String secret = UUID.randomUUID().toString() + UUID.randomUUID();
        properties.add("stockflow.security.local-jwt-secret", () -> secret);
        properties.add("spring.datasource.url", database::getJdbcUrl);
        properties.add("spring.datasource.username", database::getUsername);
        properties.add("spring.datasource.password", database::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;

    final UUID tenant = UUID.randomUUID();
    final String recipient = "private-" + tenant + "@example.com";

    JsonNode call(MockHttpServletRequestBuilder request, UUID owner, String scopes, int expected) throws Exception {
        var response = mvc.perform(request.with(jwt().jwt(builder -> builder
                        .claim("tenant_id", owner.toString()).claim("scope", scopes))))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return call(request, tenant, WRITE, 200);
    }

    static MockHttpServletRequestBuilder save(String body) {
        return put(SETTINGS).contentType("application/json").content(body);
    }

    JsonNode configure(String email, boolean enabled) throws Exception {
        return ok(save(json.createObjectNode().put("recipientEmail", email).put("enabled", enabled).toString()));
    }

    /** The contract example for this test's tenant, with one field that the contract does not have yet. */
    ObjectNode request(int quantity) throws Exception {
        var request = (ObjectNode) json.readTree(
                Path.of("../../contracts/messages/notifications/send.v1.example.json").toFile());
        request.put("messageId", UUID.randomUUID().toString()).put("tenantId", tenant.toString())
                .put("addedLater", true);
        payload(request).put("quantity", quantity).put("addedLater", true);
        return request;
    }

    static ObjectNode payload(ObjectNode request) {
        return (ObjectNode) request.get("payload");
    }

    JsonNode delivery(ObjectNode request) throws Exception {
        return ok(get(NOTIFICATIONS + "/" + request.get("messageId").asText()));
    }

    /** Waits until the delivery has the status, for example "SENT 1" with its number of attempts. */
    JsonNode awaitDelivery(ObjectNode request, String expected) throws Exception {
        await(() -> ok(get(NOTIFICATIONS)).findParents("alertId").stream()
                .filter(found -> found.get("id").equals(request.get("messageId")))
                .anyMatch(found -> expected.equals(found.get("status").asText() + " " + found.get("attempts"))));
        return delivery(request);
    }

    static void await(Callable<Boolean> condition) throws Exception {
        Instant deadline = Instant.now().plusSeconds(30);
        while (!condition.call()) {
            assertThat(Instant.now()).as("deadline").isBefore(deadline);
            Thread.sleep(50);
        }
    }
}
