package com.stockflow.inventory.integration;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.stockflow.inventory.application.port.out.ProductGateway;
import com.stockflow.inventory.domain.model.CatalogProduct;

import org.junit.jupiter.api.BeforeEach;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {
        "stockflow.events.enabled=true",
        "stockflow.security.local-jwt-secret="
                + "stockflow-stock-event-test-secret-1234567890"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
@DirtiesContext
abstract class StockEventTestSupport {

    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:17-bookworm");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    ProductGateway productGateway;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @BeforeEach
    void acceptEveryProduct() {
        when(productGateway.find(any(), any())).thenReturn(
                new CatalogProduct(true, "Ground coffee 250 g", "COFFEE-250")
        );
    }

    ResultActions register(
            UUID tenantId, UUID movementId, UUID productId,
            String type, int quantity
    ) throws Exception {

        return mockMvc.perform(post("/api/v1/inventory/movements")
                .with(jwt()
                        .jwt(token -> token.claim(
                                "tenant_id", tenantId.toString()
                        ))
                        .authorities(new SimpleGrantedAuthority(
                                "SCOPE_inventory.write"
                        )))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                        "movementId", movementId,
                        "productId", productId,
                        "type", type,
                        "quantity", quantity
                ))));
    }

    long outboxRows(UUID tenantId) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM outbox_events
                WHERE tenant_id = :tenantId
                """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
    }
}
