package com.stockflow.monitoring.integration;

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

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Testcontainers
@DirtiesContext
abstract class MonitoringTestSupport {
    static final String BASE = "/api/v1/monitoring";
    static final String SETTINGS = BASE + "/settings";
    static final String RULES = BASE + "/rules";
    static final String PRODUCTS = BASE + "/products";
    static final String READ = "monitoring.read";
    static final String WRITE = "monitoring.read monitoring.write";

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
        var response = mvc.perform(request.with(jwt().jwt(builder -> builder
                        .claim("tenant_id", owner.toString()).claim("scope", scopes))))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return call(request, tenant, WRITE, 200);
    }

    static MockHttpServletRequestBuilder save(String path, Object threshold) {
        return put(path).contentType("application/json").content("{\"lowStockThreshold\":" + threshold + "}");
    }
}
