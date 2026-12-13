package com.stockflow.expiration.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;
import com.stockflow.contracts.catalog.v1.ValidateProductRequest;
import com.stockflow.contracts.catalog.v1.ValidateProductResponse;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.*;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Testcontainers
class ExpirationIntegrationTest {
    private static final String BATCHES = "/api/v1/batches";
    private static final String SUMMARY = "/api/v1/expiration/summary";
    private static final String SETTINGS = "/api/v1/expiration/settings";
    private static final String WRITE = "catalog.read expiration.read expiration.write";
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 13);
    private static final UUID PRODUCT = UUID.randomUUID();
    private static final UUID INACTIVE = UUID.randomUUID();
    private static final UUID UNAVAILABLE = UUID.randomUUID();
    private static final String SECRET = UUID.randomUUID().toString() + UUID.randomUUID();

    @Container
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-bookworm")
            .withDatabaseName("stockflow_expiration")
            .withPassword(UUID.randomUUID().toString());

    private static Server catalog;

    @TestConfiguration
    static class FixedTime {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneId.of("America/Guayaquil"));
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws IOException {
        catalog = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
                .addService(new ProductCatalogServiceGrpc.ProductCatalogServiceImplBase() {
                    @Override
                    public void validateProduct(ValidateProductRequest request,
                                                StreamObserver<ValidateProductResponse> out) {
                        UUID id = UUID.fromString(request.getProductId());
                        if (id.equals(UNAVAILABLE)) {
                            out.onError(Status.UNAVAILABLE.asRuntimeException());
                        } else if (id.equals(PRODUCT) || id.equals(INACTIVE)) {
                            out.onNext(ValidateProductResponse.newBuilder().setProductId(id.toString())
                                    .setActive(id.equals(PRODUCT)).build());
                            out.onCompleted();
                        } else {
                            out.onError(Status.NOT_FOUND.asRuntimeException());
                        }
                    }
                }).build().start();
        properties.add("stockflow.catalog.grpc.host", () -> "127.0.0.1");
        properties.add("stockflow.catalog.grpc.port", catalog::getPort);
        properties.add("stockflow.security.local-jwt-secret", () -> SECRET);
        properties.add("spring.datasource.url", database::getJdbcUrl);
        properties.add("spring.datasource.username", database::getUsername);
        properties.add("spring.datasource.password", database::getPassword);
    }

    @AfterAll
    static void stopCatalog() {
        if (catalog != null) catalog.shutdownNow();
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final UUID tenant = UUID.randomUUID();

    private JsonNode call(MockHttpServletRequestBuilder request, UUID owner, String scopes, int expected)
            throws Exception {
        var response = mvc.perform(request.with(jwt().jwt(builder -> builder
                        .claim("tenant_id", owner.toString()).claim("scope", scopes))))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return call(request, tenant, WRITE, 200);
    }

    private MockHttpServletRequestBuilder register(UUID product, String code, int days) throws Exception {
        return post(BATCHES).contentType("application/json").content(json.writeValueAsBytes(
                Map.of("productId", product, "batchCode", code, "expiresOn", TODAY.plusDays(days).toString())));
    }

    @Test
    void enforcesTenantAndScopeAndFailsSafelyOnCatalogErrors() throws Exception {
        mvc.perform(get(BATCHES)).andExpect(status().isUnauthorized());
        call(get(BATCHES), tenant, "catalog.read", 403);
        call(get(BATCHES), tenant, "expiration.read", 200);
        call(register(PRODUCT, "A", 0), tenant, "expiration.read catalog.read", 403);
        call(register(PRODUCT, "A", 0), tenant, "expiration.write", 403);
        call(put(SETTINGS).contentType("application/json").content("{\"warningDays\":5}"),
                tenant, "expiration.read", 403);
        call(register(UUID.randomUUID(), "A", 0), tenant, WRITE, 404);
        call(register(INACTIVE, "B", 0), tenant, WRITE, 409);
        call(register(UNAVAILABLE, "C", 0), tenant, WRITE, 503);
        assertThat(ok(get(BATCHES)).size()).isZero();
    }

    @Test
    void enforcesUniquenessImmutabilityAndIdempotentClose() throws Exception {
        var batch = call(register(PRODUCT, " lot-1 ", -1), tenant, WRITE, 201);
        assertThat(batch.path("batchCode").asText()).isEqualTo("LOT-1");
        call(register(PRODUCT, "LOT-1", 0), tenant, WRITE, 409);
        var path = BATCHES + "/" + batch.path("id").asText();
        UUID other = UUID.randomUUID();
        call(get(path), other, WRITE, 404);
        call(post(path + "/close"), other, WRITE, 404);
        String changes = "{\"batchCode\":\"edited\",\"expiresOn\":\"2026-12-13\"}";
        call(put(path).contentType("application/json").content(changes), other, WRITE, 404);
        call(put(path).contentType("application/json").content(
                "{\"productId\":\"" + PRODUCT + "\"," + changes.substring(1)), tenant, WRITE, 400);
        var updated = ok(put(path).contentType("application/json").content(changes));
        assertThat(updated.path("status").asText()).isEqualTo("EXPIRES_TODAY");
        var closed = ok(post(path + "/close"));
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(ok(post(path + "/close"))).isEqualTo(closed);
        assertThat(ok(get(path))).isEqualTo(closed);
        call(put(path).contentType("application/json").content(changes), tenant, WRITE, 409);
        assertThat(ok(get(SUMMARY)).path("closed").asInt()).isOne();
        assertThat(ok(get(BATCHES).param("status", "EXPIRES_TODAY")).size()).isZero();
        assertThat(call(get(BATCHES), other, WRITE, 200).size()).isZero();
    }

    @Test
    void appliesTenantThresholdToDetailFiltersAndSummaryWithoutChangingDates() throws Exception {
        for (int days : new int[]{-1, 0, 1, 7, 8}) {
            call(register(PRODUCT, "D" + days, days), tenant, WRITE, 201);
        }
        var soon = ok(get(BATCHES).param("productId", PRODUCT.toString()).param("status", "EXPIRING_SOON"));
        assertThat(soon.size()).isEqualTo(2);
        assertThat(soon.get(1).path("expiresOn").asText()).isEqualTo("2026-12-20");
        assertThat(ok(get(BATCHES).param("productId", UUID.randomUUID().toString())).size()).isZero();
        assertThat(ok(get(BATCHES).param("limit", "1").param("offset", "1")).get(0)
                .path("status").asText()).isEqualTo("EXPIRES_TODAY");
        call(get(BATCHES).param("limit", "101"), tenant, WRITE, 400);
        call(put(SETTINGS).contentType("application/json").content("{\"warningDays\":0}"), tenant, WRITE, 400);
        ok(put(SETTINGS).contentType("application/json").content("{\"warningDays\":1}"));
        assertThat(call(get(SETTINGS), UUID.randomUUID(), WRITE, 200).path("warningDays").asInt()).isEqualTo(7);
        var detail = ok(get(BATCHES + "/" + soon.get(1).path("id").asText()));
        assertThat(detail.path("expiresOn").asText()).isEqualTo("2026-12-20");
        assertThat(detail.path("status").asText()).isEqualTo("VALID");
        assertThat(ok(get(BATCHES).param("status", "EXPIRING_SOON")).size()).isOne();
        var counts = ok(get(SUMMARY));
        assertThat(counts.path("valid").asInt()).isEqualTo(2);
        assertThat(counts.path("expiringSoon").asInt()).isOne();
        assertThat(counts.path("expiresToday").asInt()).isOne();
        assertThat(counts.path("expired").asInt()).isOne();
        assertThat(counts.path("closed").asInt()).isZero();
    }
}
