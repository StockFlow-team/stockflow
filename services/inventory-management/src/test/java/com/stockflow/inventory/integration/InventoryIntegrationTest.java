package com.stockflow.inventory.integration;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;
import com.stockflow.contracts.catalog.v1.ValidateProductRequest;
import com.stockflow.contracts.catalog.v1.ValidateProductResponse;

import com.stockflow.inventory.adapter.out.messaging.OutboxEventPublisher;


import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;

import org.junit.jupiter.api.BeforeEach;

import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import org.springframework.beans.factory.annotation.Qualifier;

import java.util.concurrent.atomic.AtomicInteger;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
class InventoryIntegrationTest {

    private static final String BASE =
            "/api/v1/inventory";

    private static final String SECRET =
            "stockflow-inventory-integration-test-secret-1234567890";

    private static final UUID MISSING_PRODUCT =
            UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final UUID INACTIVE_PRODUCT =
            UUID.fromString("00000000-0000-4000-8000-000000000002");

    private static final UUID UNAVAILABLE_PRODUCT =
            UUID.fromString("00000000-0000-4000-8000-000000000003");

    private static final UUID SLOW_PRODUCT =
            UUID.fromString(
                    "00000000-0000-4000-8000-000000000004"
            );

    private static final AtomicInteger CATALOG_CALLS =
            new AtomicInteger();

    private static final AtomicReference<UUID> FAILING_PRODUCT =
            new AtomicReference<>();

    private static final AtomicReference<String> LAST_AUTHORIZATION =
            new AtomicReference<>();

    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:17-bookworm")
                    .withDatabaseName("inventory_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    private static final Server CATALOG = startCatalog();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    @Qualifier("catalogCircuitBreaker")
    CircuitBreaker circuitBreaker;

    @BeforeEach
    void resetResilienceState() {

        circuitBreaker.reset();

        CATALOG_CALLS.set(0);

        FAILING_PRODUCT.set(null);

        LAST_AUTHORIZATION.set(null);
    }

    @DynamicPropertySource
    static void properties(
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
                () -> SECRET
        );

        registry.add(
                "stockflow.catalog.grpc.host",
                () -> "127.0.0.1"
        );

        registry.add(
                "stockflow.catalog.grpc.port",
                CATALOG::getPort
        );

        registry.add(
        "stockflow.catalog.grpc.timeout-ms",
        () -> 2000
        );

        registry.add(
                "stockflow.catalog.resilience.window-size",
                () -> 10
        );

        registry.add(
                "stockflow.catalog.resilience.minimum-calls",
                () -> 5
        );

        registry.add(
                "stockflow.catalog.resilience.failure-rate",
                () -> 50
        );

        registry.add(
                "stockflow.catalog.resilience.open-wait-seconds",
                () -> 5
        );

        registry.add(
                "stockflow.catalog.resilience.half-open-calls",
                () -> 2
        );
    }

    @AfterAll
    static void stopCatalog() {
        CATALOG.shutdownNow();
    }

    @Test
    void shouldRegisterStockAndRetrieveHistory()
            throws Exception {

        UUID productId = UUID.randomUUID();
        String token = fullToken(UUID.randomUUID());

        register(
                token,
                UUID.randomUUID(),
                productId,
                "IN",
                100
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.quantityAfter").value(100));

        register(
                token,
                UUID.randomUUID(),
                productId,
                "OUT",
                40
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.quantityAfter").value(60));

        mockMvc.perform(get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(60));

        mockMvc.perform(get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token)
                        .param("productId", productId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(get(BASE + "/items")
                        .header("Authorization", "Bearer " + token)
                        .param("maxQuantity", "60"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        assertThat(LAST_AUTHORIZATION.get())
                .isEqualTo("Bearer " + token);
    }

    @Test
    void shouldEnforceIdempotency()
            throws Exception {

        UUID productId = UUID.randomUUID();
        UUID movementId = UUID.randomUUID();

        String token = fullToken(UUID.randomUUID());

        register(token, movementId, productId, "IN", 25)
                .andExpect(status().isCreated());

        register(token, movementId, productId, "IN", 25)
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Idempotent-Replayed", "true"
                ))
                .andExpect(jsonPath("$.quantityAfter").value(25));

        register(token, movementId, productId, "IN", 50)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("IDEMPOTENCY_CONFLICT"));

        mockMvc.perform(get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(25));

        mockMvc.perform(get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void shouldRejectInsufficientStockWithoutChangingData()
            throws Exception {

        UUID productId = UUID.randomUUID();
        String token = fullToken(UUID.randomUUID());

        register(token, UUID.randomUUID(), productId, "IN", 10)
                .andExpect(status().isCreated());

        register(token, UUID.randomUUID(), productId, "OUT", 11)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("INSUFFICIENT_STOCK"));

        mockMvc.perform(get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(10));

        mockMvc.perform(get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        UUID emptyProduct = UUID.randomUUID();

        register(token, UUID.randomUUID(), emptyProduct, "OUT", 1)
                .andExpect(status().isConflict());

        // The initial zero-quantity INSERT must be rolled back.
        mockMvc.perform(get(BASE + "/items/{id}", emptyProduct)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldEnforceTenantIsolation()
            throws Exception {

        UUID productId = UUID.randomUUID();

        String tokenA = fullToken(UUID.randomUUID());
        String tokenB = fullToken(UUID.randomUUID());

        register(tokenA, UUID.randomUUID(), productId, "IN", 50)
                .andExpect(status().isCreated());

        mockMvc.perform(get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(BASE + "/items")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get(BASE + "/movements")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        register(tokenB, UUID.randomUUID(), productId, "OUT", 1)
                .andExpect(status().isConflict());

        mockMvc.perform(get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(50));
    }

    @Test
    void shouldHandleProductCatalogErrors()
            throws Exception {

        String token = fullToken(UUID.randomUUID());

        register(
                token, UUID.randomUUID(),
                MISSING_PRODUCT, "IN", 10
        )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code")
                        .value("PRODUCT_NOT_FOUND"));

        register(
                token, UUID.randomUUID(),
                INACTIVE_PRODUCT, "IN", 10
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("INACTIVE_PRODUCT"));

        register(
                token, UUID.randomUUID(),
                UNAVAILABLE_PRODUCT, "IN", 10
        )
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code")
                        .value("CATALOG_UNAVAILABLE"));

        mockMvc.perform(get(BASE + "/items")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void shouldEnforceAuthenticationAndValidation()
            throws Exception {

        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        mockMvc.perform(get(BASE + "/items"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get(BASE + "/items")
                        .header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());

        String readOnly = token(
                tenantId,
                "inventory.read"
        );

        register(readOnly, UUID.randomUUID(), productId, "IN", 10)
                .andExpect(status().isForbidden());

        String writeOnly = token(
                tenantId,
                "inventory.write"
        );

        register(writeOnly, UUID.randomUUID(), productId, "IN", 10)
                .andExpect(status().isForbidden());

        String fullToken = fullToken(tenantId);

        register(fullToken, UUID.randomUUID(), productId, "IN", -1)
                .andExpect(status().isBadRequest());

        register(fullToken, UUID.randomUUID(), productId, "INVALID", 1)
                .andExpect(status().isBadRequest());

        String invalidBody = mapper.writeValueAsString(Map.of(
                "movementId", UUID.randomUUID(),
                "productId", productId,
                "type", "IN",
                "quantity", 10,
                "tenantId", UUID.randomUUID()
        ));

        mockMvc.perform(post(BASE + "/movements")
                        .header(
                                "Authorization",
                                "Bearer " + fullToken
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldPreventConcurrentOverselling() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        String token = fullToken(tenantId);

        register(token, UUID.randomUUID(), productId, "IN", 10)
                .andExpect(status().isCreated());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Integer> withdrawal = () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new TimeoutException("Concurrent start timed out");
            }
            return register(token, UUID.randomUUID(), productId, "OUT", 7)
                    .andReturn().getResponse().getStatus();
        };

        try {
            Future<Integer> first = executor.submit(withdrawal);
            Future<Integer> second = executor.submit(withdrawal);

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(java.util.List.of(
                    first.get(30, TimeUnit.SECONDS),
                    second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        mockMvc.perform(get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(3));

        mockMvc.perform(get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token)
                        .param("productId", productId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void shouldHandleRealGrpcDeadlineWithoutPersistingMovement()
            throws Exception {

        String token = fullToken(UUID.randomUUID());

        // Warm up the gRPC connection.

        UUID healthyProduct = UUID.randomUUID();

        register(
                token,
                UUID.randomUUID(),
                healthyProduct,
                "IN",
                10
        ).andExpect(status().isCreated());

        int callsBeforeTimeout = CATALOG_CALLS.get();

        UUID movementId = UUID.randomUUID();

        register(
                token,
                movementId,
                SLOW_PRODUCT,
                "IN",
                20
        )
                .andExpect(status().isServiceUnavailable())

                .andExpect(jsonPath("$.code")
                        .value("CATALOG_UNAVAILABLE"))

                .andExpect(result ->
                        assertThat(
                                result.getResponse()
                                        .getContentAsString()
                        ).contains("configured deadline")
                );

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(callsBeforeTimeout + 1);

        assertThat(
                circuitBreaker.getMetrics()
                        .getNumberOfFailedCalls()
        ).isEqualTo(1);

        assertThat(circuitBreaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);

        mockMvc.perform(
                get(BASE + "/items/{id}", SLOW_PRODUCT)
                        .header("Authorization", "Bearer " + token)
        ).andExpect(status().isNotFound());

        mockMvc.perform(
                get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token)
                        .param("productId", SLOW_PRODUCT.toString())
        )
                .andExpect(status().isOk())

                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void shouldNotOpenCircuitForMissingProducts()
            throws Exception {

        String token = fullToken(UUID.randomUUID());

        for (int i = 0; i < 5; i++) {

            register(
                    token,
                    UUID.randomUUID(),
                    MISSING_PRODUCT,
                    "IN",
                    10
            )
                    .andExpect(status().isNotFound())

                    .andExpect(jsonPath("$.code")
                            .value("PRODUCT_NOT_FOUND"));
        }

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(5);

        assertThat(
                circuitBreaker.getMetrics()
                        .getNumberOfFailedCalls()
        ).isZero();

        assertThat(
                circuitBreaker.getMetrics()
                        .getNumberOfBufferedCalls()
        ).isZero();

        assertThat(circuitBreaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);

        UUID validProduct = UUID.randomUUID();

        register(
                token,
                UUID.randomUUID(),
                validProduct,
                "IN",
                15
        )
                .andExpect(status().isCreated())

                .andExpect(jsonPath("$.quantityAfter").value(15));

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(6);
    }

    @Test
    void shouldOpenCircuitPreserveInventoryAndRecover()
            throws Exception {

        String token = fullToken(UUID.randomUUID());

        UUID productId = UUID.randomUUID();

        UUID initialMovement = UUID.randomUUID();

        // 1. Register initial stock.

        register(
                token,
                initialMovement,
                productId,
                "IN",
                100
        )
                .andExpect(status().isCreated())

                .andExpect(jsonPath("$.quantityAfter").value(100));

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(1);

        // 2. Simulate Product Catalog failures.

        FAILING_PRODUCT.set(productId);

        for (int i = 0; i < 4; i++) {

            register(
                    token,
                    UUID.randomUUID(),
                    productId,
                    "IN",
                    20
            )
                    .andExpect(status().isServiceUnavailable())

                    .andExpect(jsonPath("$.code")
                            .value("CATALOG_UNAVAILABLE"));
        }

        // One success and four failures:
        // failure rate = 80%.

        assertThat(circuitBreaker.getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(5);

        // 3. Verify that the open circuit rejects new RPCs.

        int callsBeforeRejection = CATALOG_CALLS.get();

        UUID rejectedMovement = UUID.randomUUID();

        register(
                token,
                rejectedMovement,
                productId,
                "IN",
                50
        )
                .andExpect(status().isServiceUnavailable())

                .andExpect(jsonPath("$.code")
                        .value("CATALOG_UNAVAILABLE"));

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(callsBeforeRejection);

        // 4. Replay an existing movement while the circuit is open.

        register(
                token,
                initialMovement,
                productId,
                "IN",
                100
        )
                .andExpect(status().isOk())

                .andExpect(header().string(
                        "Idempotent-Replayed",
                        "true"
                ))

                .andExpect(jsonPath("$.quantityAfter").value(100));

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(callsBeforeRejection);

        // 5. Verify inventory consistency.

        mockMvc.perform(
                get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + token)
        )
                .andExpect(status().isOk())

                .andExpect(jsonPath("$.quantity").value(100));

        mockMvc.perform(
                get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token)
                        .param("productId", productId.toString())
        )
                .andExpect(status().isOk())

                .andExpect(jsonPath("$.length()").value(1));

        // 6. Restore the simulated dependency.

        FAILING_PRODUCT.set(null);

        // Wait for the configured open-state duration.

        Thread.sleep(5200);

        // 7. Retry the previously rejected movement.

        register(
                token,
                rejectedMovement,
                productId,
                "IN",
                50
        )
                .andExpect(status().isCreated())

                .andExpect(jsonPath("$.quantityAfter").value(150));

        assertThat(circuitBreaker.getState())
                .isEqualTo(CircuitBreaker.State.HALF_OPEN);

        // 8. Execute the second recovery request.

        register(
                token,
                UUID.randomUUID(),
                productId,
                "OUT",
                10
        )
                .andExpect(status().isCreated())

                .andExpect(jsonPath("$.quantityAfter").value(140));

        assertThat(circuitBreaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);

        assertThat(CATALOG_CALLS.get())
                .isEqualTo(callsBeforeRejection + 2);

        // 9. Verify the final persisted inventory.

        mockMvc.perform(
                get(BASE + "/items/{id}", productId)
                        .header("Authorization", "Bearer " + token)
        )
                .andExpect(status().isOk())

                .andExpect(jsonPath("$.quantity").value(140));

        mockMvc.perform(
                get(BASE + "/movements")
                        .header("Authorization", "Bearer " + token)
                        .param("productId", productId.toString())
        )
                .andExpect(status().isOk())

                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void shouldRecordEventsWithoutPublishingByDefault(
            @Autowired ApplicationContext context,
            @Autowired JdbcClient jdbc
    ) throws Exception {

        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        int catalogCalls = CATALOG_CALLS.get();

        register(
                fullToken(tenantId),
                UUID.randomUUID(),
                productId,
                "IN",
                10
        ).andExpect(status().isCreated());

        assertThat(CATALOG_CALLS.get()).isEqualTo(catalogCalls + 1);

        assertThat(context.getBeanNamesForType(
                OutboxEventPublisher.class
        )).isEmpty();

        assertThat(jdbc.sql("""
                SELECT published_at IS NULL
                FROM outbox_events
                WHERE tenant_id = :tenantId
                """)
                .param("tenantId", tenantId)
                .query(Boolean.class)
                .list()
        ).containsExactly(true);

        // The name and the SKU come from the answer that validated the product.
        assertThat(jdbc.sql("""
                SELECT payload -> 'payload' ->> 'productName',
                       payload -> 'payload' ->> 'productSku'
                FROM outbox_events
                WHERE tenant_id = :tenantId
                """)
                .param("tenantId", tenantId)
                .query((row, index) ->
                        row.getString(1) + " / " + row.getString(2))
                .list()
        ).containsExactly("Integration Test Product / TEST-"
                + productId.toString().substring(0, 8));
    }

    private ResultActions register(
            String token, UUID movementId, UUID productId,
            String type, int quantity
    ) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
                "movementId", movementId,
                "productId", productId,
                "type", type,
                "quantity", quantity
        ));

        return mockMvc.perform(post(BASE + "/movements")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String fullToken(UUID tenantId) throws Exception {
        return token(tenantId, "inventory.read inventory.write catalog.read");
    }

    private static String token(UUID tenantId, String scope) throws Exception {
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
                new JWSHeader(JWSAlgorithm.HS256), claims
        );
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }

    private static Server startCatalog() {
        Metadata.Key<String> authorization = Metadata.Key.of(
                "authorization", Metadata.ASCII_STRING_MARSHALLER
        );

        try {
            return NettyServerBuilder
                    .forAddress(new InetSocketAddress("127.0.0.1", 0))
                    .intercept(new ServerInterceptor() {
                        @Override
                        public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                                ServerCall<ReqT, RespT> call,
                                Metadata headers,
                                ServerCallHandler<ReqT, RespT> next
                        ) {
                            LAST_AUTHORIZATION.set(headers.get(authorization));
                            return next.startCall(call, headers);
                        }
                    })
                    .addService(new ProductCatalogServiceGrpc.ProductCatalogServiceImplBase() {
                        @Override
                        public void validateProduct(
                                ValidateProductRequest request,
                                StreamObserver<ValidateProductResponse> observer
                        ) {
                            UUID productId = UUID.fromString(request.getProductId());

                            CATALOG_CALLS.incrementAndGet();

                            if (SLOW_PRODUCT.equals(productId)) {

                                // Deliberately leave the RPC without a response.
                                // The client deadline must terminate the request.

                                return;
                            }

                            if (productId.equals(FAILING_PRODUCT.get())) {

                                observer.onError(
                                        Status.UNAVAILABLE
                                                .withDescription("Simulated dependency failure")
                                                .asRuntimeException()
                                );

                                return;
                            }

                            if (MISSING_PRODUCT.equals(productId)) {
                                observer.onError(Status.NOT_FOUND
                                        .withDescription("Product not found")
                                        .asRuntimeException());
                                return;
                            }

                            if (UNAVAILABLE_PRODUCT.equals(productId)) {
                                observer.onError(Status.UNAVAILABLE
                                        .withDescription("Catalog unavailable")
                                        .asRuntimeException());
                                return;
                            }

                            observer.onNext(ValidateProductResponse.newBuilder()
                                    .setProductId(productId.toString())
                                    .setSku("TEST-" + productId.toString().substring(0, 8))
                                    .setName("Integration Test Product")
                                    .setActive(!INACTIVE_PRODUCT.equals(productId))
                                    .build());
                            observer.onCompleted();
                        }
                    })
                    .build()
                    .start();
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Could not start test catalog", exception);
        }
    }
}
