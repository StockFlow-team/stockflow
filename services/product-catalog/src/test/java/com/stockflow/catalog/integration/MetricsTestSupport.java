package com.stockflow.catalog.integration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Testcontainers
@DirtiesContext
abstract class MetricsTestSupport {
    @Container
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-bookworm");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        String secret = UUID.randomUUID().toString() + UUID.randomUUID();
        properties.add("stockflow.security.local-jwt-secret", () -> secret);
        properties.add("stockflow.grpc.port", () -> 0);
        properties.add("spring.datasource.url", database::getJdbcUrl);
        properties.add("spring.datasource.username", database::getUsername);
        properties.add("spring.datasource.password", database::getPassword);
    }

    @Autowired MockMvc mvc;
}
