package com.stockflow.inventory.integration;

import com.fasterxml.jackson.databind.JsonNode;

import com.stockflow.inventory.domain.model.CatalogProduct;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;

import org.junit.jupiter.api.Test;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.kafka.KafkaContainer;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StockEventPublishingTest extends StockEventTestSupport {

    private static final String TOPIC = "inventory.stock-changed.v1";

    private static final Path EXAMPLE = Path.of(
            "../../contracts/events/inventory/stock-changed.v1.example.json"
    );

    @Container
    static final KafkaContainer kafka =
            new KafkaContainer("apache/kafka:3.9.2");

    @DynamicPropertySource
    static void broker(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.kafka.bootstrap-servers",
                kafka::getBootstrapServers
        );
        registry.add("stockflow.events.publish-interval-ms", () -> 200);
    }

    @Test
    void shouldPublishMovementAsDefinedByTheContract() throws Exception {

        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID movementId = UUID.randomUUID();

        String response = register(
                tenantId, movementId, productId, "IN", 20
        )
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        // readEvents only returns records with the expected key.
        JsonNode event = readEvents(tenantId, productId, 1).getFirst();
        JsonNode example = mapper.readTree(EXAMPLE.toFile());

        assertThat(fields(event)).isEqualTo(fields(example));
        assertThat(fields(event.get("payload")))
                .isEqualTo(fields(example.get("payload")));

        for (String constant : List.of(
                "eventType", "schemaVersion", "source"
        )) {
            assertThat(event.get(constant))
                    .isEqualTo(example.get(constant));
        }

        assertThat(UUID.fromString(event.get("eventId").asText()))
                .isNotEqualTo(movementId);
        assertThat(event.get("tenantId").asText())
                .isEqualTo(tenantId.toString());
        assertThat(event.get("correlationId").asText())
                .isEqualTo(movementId.toString());

        assertThat(event.get("occurredAt").asText()).endsWith("Z");
        assertThat(Instant.parse(event.get("occurredAt").asText()))
                .isEqualTo(Instant.parse(
                        mapper.readTree(response).get("createdAt").asText()
                ));

        JsonNode payload = event.get("payload");

        assertThat(payload.get("movementId").asText())
                .isEqualTo(movementId.toString());
        assertThat(payload.get("productId").asText())
                .isEqualTo(productId.toString());
        assertThat(payload.get("productName").asText())
                .isEqualTo("Ground coffee 250 g");
        assertThat(payload.get("productSku").asText())
                .isEqualTo("COFFEE-250");
        assertThat(payload.get("movementType").asText()).isEqualTo("IN");
        assertThat(payload.get("quantity").isIntegralNumber()).isTrue();
        assertThat(payload.get("quantity").asLong()).isEqualTo(20);
        assertThat(payload.get("quantityAfter").asLong()).isEqualTo(20);
    }

    @Test
    void shouldPublishWithoutAnUnknownNameOrSku() throws Exception {

        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        // An empty string is how gRPC answers an absent value.
        when(productGateway.find(any(), any())).thenReturn(
                new CatalogProduct(true, "x".repeat(151), "")
        );

        register(tenantId, UUID.randomUUID(), productId, "IN", 20)
                .andExpect(status().isCreated());

        assertThat(fields(readEvents(tenantId, productId, 1)
                .getFirst().get("payload")))
                .containsExactly(
                        "movementId", "movementType", "productId",
                        "quantity", "quantityAfter"
                );
    }

    @Test
    void shouldKeepTheOrderOfMovementsOfOneProduct() throws Exception {

        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        register(tenantId, UUID.randomUUID(), productId, "IN", 20)
                .andExpect(status().isCreated());
        register(tenantId, UUID.randomUUID(), productId, "OUT", 15)
                .andExpect(status().isCreated());
        register(tenantId, UUID.randomUUID(), productId, "IN", 7)
                .andExpect(status().isCreated());

        assertThat(quantitiesAfter(readEvents(tenantId, productId, 3)))
                .containsExactly(20L, 5L, 12L);
    }

    @Test
    void shouldNotPublishReplaysOrRejectedMovements() throws Exception {

        UUID tenantId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID movementId = UUID.randomUUID();

        register(tenantId, movementId, productId, "IN", 10)
                .andExpect(status().isCreated());
        register(tenantId, movementId, productId, "IN", 10)
                .andExpect(status().isOk());
        register(tenantId, movementId, productId, "IN", 11)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        register(tenantId, UUID.randomUUID(), productId, "OUT", 11)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));

        // Events are ordered, so an unwanted one would arrive before this.
        register(tenantId, UUID.randomUUID(), productId, "OUT", 4)
                .andExpect(status().isCreated());

        assertThat(quantitiesAfter(readEvents(tenantId, productId, 2)))
                .containsExactly(10L, 6L);
        assertThat(outboxRows(tenantId)).isEqualTo(2);
    }

    private List<JsonNode> readEvents(
            UUID tenantId, UUID productId, int expected
    ) throws Exception {

        List<JsonNode> events = new ArrayList<>();
        Instant deadline = Instant.now().plusSeconds(20);

        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                UUID.randomUUID().toString(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                // Discover the topic quickly if it does not exist yet.
                ConsumerConfig.METADATA_MAX_AGE_CONFIG, 500
        ), new StringDeserializer(), new StringDeserializer())) {

            consumer.subscribe(List.of(TOPIC));

            while (events.size() < expected
                    && Instant.now().isBefore(deadline)) {

                for (ConsumerRecord<String, String> message
                        : consumer.poll(Duration.ofMillis(200))) {

                    if (message.key().equals(tenantId + ":" + productId)) {
                        events.add(mapper.readTree(message.value()));
                    }
                }
            }
        }

        assertThat(events).hasSize(expected);
        return events;
    }

    private static List<Long> quantitiesAfter(List<JsonNode> events) {
        return events.stream()
                .map(event -> event.at("/payload/quantityAfter").asLong())
                .toList();
    }

    private static Set<String> fields(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
