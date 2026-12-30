package com.stockflow.alert.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockflow.alert.application.port.in.AlertUseCase;
import com.stockflow.alert.application.port.in.AlertUseCase.ThresholdChange;
import com.stockflow.alert.domain.model.AlertCondition;
import com.stockflow.alert.domain.model.ThresholdStatus;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Testcontainers
@DirtiesContext
abstract class AlertTestSupport {
    static final String ALERTS = "/api/v1/alerts";
    static final String READ = "alerts.read";
    static final String WRITE = "alerts.read alerts.write";
    static final String USER = "user-1";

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
    @Autowired AlertUseCase service;

    final UUID tenant = UUID.randomUUID();
    final UUID product = UUID.randomUUID();

    JsonNode call(MockHttpServletRequestBuilder request, UUID owner, String scopes, int expected) throws Exception {
        var response = mvc.perform(request.with(jwt().jwt(builder -> builder.subject(USER)
                        .claim("tenant_id", owner.toString()).claim("scope", scopes))))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return call(request, tenant, WRITE, 200);
    }

    static MockHttpServletRequestBuilder acknowledge(String id) {
        return post(ALERTS + "/" + id + "/acknowledge");
    }

    void change(UUID owner, UUID item, ThresholdStatus status, int quantity) {
        service.thresholdChanged(new ThresholdChange(UUID.randomUUID(), owner, UUID.randomUUID(), item,
                null, null, AlertCondition.LOW_STOCK, status, quantity, 10, Instant.now()));
    }

    /** Newest first, for example "OPEN 5". */
    List<String> summaries() throws Exception {
        return ok(get(ALERTS)).findParents("productId").stream()
                .map(alert -> alert.get("status").asText() + " " + alert.get("quantity")).toList();
    }

    long requests(UUID owner, boolean onlyPending) {
        return jdbc.sql("SELECT count(*) FROM outbox_messages WHERE tenant_id = :tenant"
                        + (onlyPending ? " AND published_at IS NULL" : ""))
                .param("tenant", owner).query(Long.class).single();
    }

    static void await(Callable<Boolean> condition) throws Exception {
        Instant deadline = Instant.now().plusSeconds(30);
        while (!condition.call()) {
            assertThat(Instant.now()).as("deadline").isBefore(deadline);
            Thread.sleep(50);
        }
    }
}
