package com.stockflow.replenishment.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Testcontainers
@DirtiesContext
abstract class ReplenishmentTestSupport {
    static final String BASE = "/api/v1/replenishment";
    static final String SETTINGS = BASE + "/settings";
    static final String TARGETS = BASE + "/targets";
    static final String SUGGESTIONS = BASE + "/suggestions";
    static final String READ = "replenishment.read";
    static final String WRITE = "replenishment.read replenishment.write";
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

    static MockHttpServletRequestBuilder save(String path, Object target) {
        return put(path).contentType("application/json").content("{\"targetStock\":" + target + "}");
    }

    static MockHttpServletRequestBuilder accept(String id) {
        return post(SUGGESTIONS + "/" + id + "/accept");
    }

    static MockHttpServletRequestBuilder dismiss(String id) {
        return post(SUGGESTIONS + "/" + id + "/dismiss");
    }

    /** Newest first, for example "PENDING 5/20 15" for quantity 5, target 20 and 15 units. */
    List<String> summaries() throws Exception {
        return summaries(tenant);
    }

    List<String> summaries(UUID owner) throws Exception {
        return call(get(SUGGESTIONS), owner, READ, 200).findParents("suggestedUnits").stream()
                .map(suggestion -> suggestion.get("status").asText() + " " + suggestion.get("quantity") + "/"
                        + suggestion.get("targetStock") + " " + suggestion.get("suggestedUnits")).toList();
    }

    String newestId() throws Exception {
        return ok(get(SUGGESTIONS)).get(0).get("id").asText();
    }

    static void await(Callable<Boolean> condition) throws Exception {
        Instant deadline = Instant.now().plusSeconds(30);
        while (!condition.call()) {
            assertThat(Instant.now()).as("deadline").isBefore(deadline);
            Thread.sleep(50);
        }
    }
}
