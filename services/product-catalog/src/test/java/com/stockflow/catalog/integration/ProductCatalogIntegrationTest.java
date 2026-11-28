
package com.stockflow.catalog.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;
import com.stockflow.contracts.catalog.v1.ValidateProductRequest;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
class ProductCatalogIntegrationTest {

    private static final String TEST_SECRET =
        "stockflow-integration-test-only-secret-1234567890";

    private static final String BASE_URL = "/api/v1/products";

    @Container
    static final PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>("postgres:17-bookworm")
            .withDatabaseName("catalog_test")
            .withUsername("test_user")
            .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(
        DynamicPropertyRegistry registry
    ) {
        registry.add(
            "spring.datasource.url",
            postgres::getJdbcUrl
        );

        registry.add(
            "spring.datasource.username",
            postgres::getUsername
        );

        registry.add(
            "spring.datasource.password",
            postgres::getPassword
        );

        registry.add(
            "stockflow.security.local-jwt-secret",
            () -> TEST_SECRET
        );

        registry.add(
            "stockflow.grpc.port",
            () -> 0
        );

        registry.add(
            "stockflow.grpc.host",
            () -> "127.0.0.1"
        );
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    Server catalogGrpcServer;

    @Test
    void shouldCreateListUpdateAndDeactivateProduct()
        throws Exception {

        UUID tenant = UUID.randomUUID();

        String token = token(
            tenant,
            "catalog.read catalog.write"
        );

        String id = createProduct(token, "MILK-001");

        mockMvc.perform(get(BASE_URL)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(id))
            .andExpect(jsonPath("$[0].tenantId")
                .value(tenant.toString()));

        mockMvc.perform(put(BASE_URL + "/{id}", id)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody(
                    "MILK-001",
                    "Updated Milk"
                )))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Updated Milk"))
            .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(delete(BASE_URL + "/{id}", id)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isNoContent());

        mockMvc.perform(get(BASE_URL + "/{id}", id)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false))
            .andExpect(jsonPath("$.version").value(2));

        mockMvc.perform(put(BASE_URL + "/{id}", id)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody(
                    "MILK-002",
                    "Inactive Product"
                )))
            .andExpect(status().isConflict());
    }

    @Test
    void shouldEnforceSkuUniquenessAndTenantIsolation()
        throws Exception {

        String tokenA = token(
            UUID.randomUUID(),
            "catalog.read catalog.write"
        );

        String tokenB = token(
            UUID.randomUUID(),
            "catalog.read catalog.write"
        );

        String productA = createProduct(tokenA, "SHARED-001");

        mockMvc.perform(post(BASE_URL)
                .header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody(
                    "shared-001",
                    "Duplicate Product"
                )))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("DUPLICATE_SKU"));

        mockMvc.perform(get(BASE_URL + "/{id}", productA)
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());

        mockMvc.perform(put(BASE_URL + "/{id}", productA)
                .header("Authorization", "Bearer " + tokenB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody(
                    "SHARED-001",
                    "Unauthorized Update"
                )))
            .andExpect(status().isNotFound());

        mockMvc.perform(delete(BASE_URL + "/{id}", productA)
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());

        String productB = createProduct(tokenB, "SHARED-001");

        assertThat(productB).isNotEqualTo(productA);

        mockMvc.perform(get(BASE_URL)
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(productB));
    }

    @Test
    void shouldEnforceAuthenticationPermissionsAndValidation()
        throws Exception {

        mockMvc.perform(get(BASE_URL))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get(BASE_URL)
                .header("Authorization", "Bearer invalid-token"))
            .andExpect(status().isUnauthorized());

        String readOnlyToken = token(
            UUID.randomUUID(),
            "catalog.read"
        );

        mockMvc.perform(post(BASE_URL)
                .header(
                    "Authorization",
                    "Bearer " + readOnlyToken
                )
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody("TEST-001", "Product")))
            .andExpect(status().isForbidden());

        String writeToken = token(
            UUID.randomUUID(),
            "catalog.read catalog.write"
        );

        mockMvc.perform(post(BASE_URL)
                .header(
                    "Authorization",
                    "Bearer " + writeToken
                )
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody("TEST-001", "")))
            .andExpect(status().isBadRequest());

        String unauthorizedTenantBody = objectMapper
            .writeValueAsString(Map.of(
                "sku", "TEST-002",
                "name", "Product",
                "category", "Testing",
                "tenantId", UUID.randomUUID().toString()
            ));

        mockMvc.perform(post(BASE_URL)
                .header(
                    "Authorization",
                    "Bearer " + writeToken
                )
                .contentType(MediaType.APPLICATION_JSON)
                .content(unauthorizedTenantBody))
            .andExpect(status().isBadRequest());
    }

    @Test
    void shouldValidateProductsThroughAuthenticatedGrpc()
        throws Exception {

        String tokenA = token(
            UUID.randomUUID(),
            "catalog.read catalog.write"
        );

        String tokenB = token(
            UUID.randomUUID(),
            "catalog.read"
        );

        String id = createProduct(tokenA, "GRPC-001");

        ManagedChannel channel = ManagedChannelBuilder
            .forAddress(
                "127.0.0.1",
                catalogGrpcServer.getPort()
            )
            .usePlaintext()
            .build();

        try {
            var request = ValidateProductRequest.newBuilder()
                .setProductId(id)
                .build();

            var stubA = authenticatedStub(channel, tokenA);

            var response = stubA.validateProduct(request);

            assertThat(response.getProductId()).isEqualTo(id);
            assertThat(response.getSku()).isEqualTo("GRPC-001");
            assertThat(response.getActive()).isTrue();

            var stubB = authenticatedStub(channel, tokenB);

            StatusRuntimeException notFound = assertThrows(
                StatusRuntimeException.class,
                () -> stubB.validateProduct(request)
            );

            assertThat(notFound.getStatus().getCode())
                .isEqualTo(Status.Code.NOT_FOUND);

            var unauthenticatedStub = ProductCatalogServiceGrpc
                .newBlockingStub(channel)
                .withDeadlineAfter(5, TimeUnit.SECONDS);

            StatusRuntimeException unauthorized = assertThrows(
                StatusRuntimeException.class,
                () -> unauthenticatedStub.validateProduct(request)
            );

            assertThat(unauthorized.getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);

            mockMvc.perform(delete(BASE_URL + "/{id}", id)
                    .header(
                        "Authorization",
                        "Bearer " + tokenA
                    ))
                .andExpect(status().isNoContent());

            assertThat(stubA.validateProduct(request).getActive())
                .isFalse();

        } finally {
            channel.shutdownNow()
                .awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private ProductCatalogServiceGrpc.ProductCatalogServiceBlockingStub
        authenticatedStub(
            ManagedChannel channel,
            String token
        ) {

        Metadata metadata = new Metadata();

        metadata.put(
            Metadata.Key.of(
                "authorization",
                Metadata.ASCII_STRING_MARSHALLER
            ),
            "Bearer " + token
        );

        return ProductCatalogServiceGrpc
            .newBlockingStub(channel)
            .withInterceptors(
                MetadataUtils.newAttachHeadersInterceptor(metadata)
            )
            .withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    private String createProduct(
        String token,
        String sku
    ) throws Exception {

        String response = mockMvc.perform(post(BASE_URL)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(productBody(sku, "Test Product")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.active").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();

        JsonNode json = objectMapper.readTree(response);

        return json.get("id").asText();
    }

    private String productBody(
        String sku,
        String name
    ) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
            "sku", sku,
            "name", name,
            "description", "Integration test product",
            "category", "Testing"
        ));
    }

    private static String token(
        UUID tenantId,
        String scope
    ) throws Exception {

        Instant now = Instant.now();

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .issuer("stockflow-local")
            .subject("integration-test")
            .audience("stockflow-local")
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(600)))
            .claim("tenant_id", tenantId.toString())
            .claim("scope", scope)
            .build();

        SignedJWT jwt = new SignedJWT(
            new JWSHeader(JWSAlgorithm.HS256),
            claims
        );

        jwt.sign(new MACSigner(
            TEST_SECRET.getBytes(StandardCharsets.UTF_8)
        ));

        return jwt.serialize();
    }
}
