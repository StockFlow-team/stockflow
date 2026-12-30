package com.stockflow.monitoring.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stockflow.monitoring.application.port.out.MonitoringRepository;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The path from a stock event on Kafka to a threshold event on Kafka. */
@ExtendWith(OutputCaptureExtension.class)
class ThresholdEventsTest extends MonitoringTestSupport {
    private static final String STOCK_TOPIC = "inventory.stock-changed.v1";
    private static final String THRESHOLD_TOPIC = "monitoring.threshold-reached.v1";
    private static final Path CONTRACTS = Path.of("../../contracts/events");

    @Container
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.9.2");

    @DynamicPropertySource
    static void events(DynamicPropertyRegistry properties) {
        properties.add("stockflow.events.enabled", () -> true);
        properties.add("stockflow.events.publish-interval-ms", () -> 200);
        properties.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired KafkaTemplate<String, String> producer;
    @MockitoSpyBean MonitoringRepository repository;

    @Test
    void turnsTheContractExampleIntoAThresholdEvent() throws Exception {
        var stock = example("inventory/stock-changed.v1.example.json");
        UUID owner = UUID.fromString(stock.get("tenantId").asText());
        UUID item = UUID.fromString(stock.at("/payload/productId").asText());
        // The example quantity is 20, so this default makes it low.
        call(save(SETTINGS, 20), owner, WRITE, 200);

        send(owner, item, stock.toString());

        var event = readEvents(owner, item, 1).getFirst();
        var expected = example("monitoring/threshold-reached.v1.example.json");
        assertThat(fields(event)).isEqualTo(fields(expected));
        assertThat(fields(event.get("payload"))).isEqualTo(fields(expected.get("payload")));
        for (String constant : List.of("eventType", "schemaVersion", "source")) {
            assertThat(event.get(constant)).isEqualTo(expected.get(constant));
        }
        assertThat(event.get("tenantId")).isEqualTo(stock.get("tenantId"));
        assertThat(event.get("correlationId")).isEqualTo(stock.get("correlationId"));
        assertThat(event.get("eventId")).isNotEqualTo(stock.get("eventId"));
        assertThat(event.get("occurredAt").asText()).endsWith("Z");
        assertThat(Instant.parse(event.get("occurredAt").asText())).isBeforeOrEqualTo(Instant.now());
        assertThat(event.get("payload")).isEqualTo(json.readTree("""
                {"productId":"%s","productName":"Ground coffee 250 g","productSku":"COFFEE-250","condition":"LOW_STOCK","status":"REACHED","quantity":20,"threshold":20}
                """.formatted(item)));
    }

    @Test
    void acceptsEventsWithoutAUsableNameOrSku() throws Exception {
        var old = stockEvent(5);
        ((ObjectNode) old.get("payload")).remove(List.of("productName", "productSku"));
        send(old);
        var unusable = stockEvent(20);
        ((ObjectNode) unusable.get("payload")).put("productName", "x".repeat(151)).put("productSku", "S\0");
        send(unusable);
        var longest = stockEvent(4);
        ((ObjectNode) longest.get("payload")).put("productName", "x".repeat(150)).put("productSku", "S".repeat(64));
        send(longest);

        var payloads = readEvents(tenant, product, 3).stream().map(event -> event.get("payload")).toList();
        for (var unknown : payloads.subList(0, 2)) {
            assertThat(fields(unknown)).containsExactly("condition", "productId", "quantity", "status", "threshold");
        }
        assertThat(payloads.getLast().get("productName").asText()).isEqualTo("x".repeat(150));
        assertThat(payloads.getLast().get("productSku").asText()).isEqualTo("S".repeat(64));
    }

    @Test
    void publishesOnlyTheCrossingsInOrder() throws Exception {
        for (int quantity : List.of(20, 5, 4, 12)) send(stockEvent(quantity));

        // This last crossing arrives after any unwanted event.
        send(stockEvent(1));

        assertThat(summaries(3)).containsExactly("REACHED 5", "CLEARED 12", "REACHED 1");
    }

    @Test
    void ignoresARepeatedEvent() throws Exception {
        var first = stockEvent(20);
        send(first);
        send(stockEvent(5));
        send(first);
        send(stockEvent(4));
        awaitQuantity(4);
        send(first);
        send(stockEvent(12));

        // Applying the repeated quantity of 20 would have cleared the state earlier.
        assertThat(summaries(2)).containsExactly("REACHED 5", "CLEARED 12");
        assertThat(ok(get(PRODUCTS)).get(0).get("quantity").asInt()).isEqualTo(12);
    }

    @Test
    void skipsInvalidMessagesOnceAndContinues(CapturedOutput output) throws Exception {
        List<String> invalid = new ArrayList<>(List.of("{\"private-text", "null", "[]"));
        List<Consumer<ObjectNode>> changes = List.of(
                event -> event.remove("eventId"),
                event -> event.put("tenantId", "private-text"),
                event -> event.put("schemaVersion", 2),
                event -> event.put("eventType", "private-text"),
                event -> event.remove("payload"),
                event -> ((ObjectNode) event.get("payload")).remove("productId"),
                event -> ((ObjectNode) event.get("payload")).put("quantityAfter", -1),
                event -> ((ObjectNode) event.get("payload")).put("quantityAfter", 1_000_000_000_001L),
                event -> ((ObjectNode) event.get("payload")).put("quantityAfter", 1.5));
        for (var change : changes) {
            var event = stockEvent(1);
            change.accept(event);
            invalid.add(event.toString());
        }
        for (String message : invalid) send(tenant, product, message);
        producer.send(STOCK_TOPIC, tenant + ":" + product, null).get();

        send(stockEvent(9));

        assertThat(summaries(1)).containsExactly("REACHED 9");
        var skipped = output.toString().lines().filter(line -> line.contains("Skipped stock event")).toList();
        assertThat(skipped).hasSize(invalid.size() + 1)
                .allMatch(line -> line.matches(".*inventory\\.stock-changed\\.v1-\\d+@\\d+: .*"));
        assertThat(output).doesNotContain("private-text").doesNotContain("quantityAfter\"");
    }

    @Test
    void retriesATemporaryFailureWithoutLosingTheEvent(CapturedOutput output) throws Exception {
        // The stock is saved after the event is marked as processed, so that mark must roll back.
        // ClassCastException is one that Spring Kafka would skip by default.
        doThrow(new DataAccessResourceFailureException("Simulated"), new ClassCastException("Simulated"))
                .doCallRealMethod()
                .when(repository).saveStock(any(), any(), any());

        send(stockEvent(5));
        send(stockEvent(12));

        assertThat(summaries(2)).containsExactly("REACHED 5", "CLEARED 12");
        assertThat(output.toString().lines().filter(line -> line.contains("will be retried"))).hasSize(2);
        assertThat(output).doesNotContain("\tat ").doesNotContain("quantityAfter");
    }

    private ObjectNode example(String path) throws Exception {
        return (ObjectNode) json.readTree(CONTRACTS.resolve(path).toFile());
    }

    /** The contract example for this test's product, with one field that the contract does not have yet. */
    private ObjectNode stockEvent(int quantityAfter) throws Exception {
        var event = example("inventory/stock-changed.v1.example.json");
        event.put("eventId", UUID.randomUUID().toString()).put("tenantId", tenant.toString()).put("addedLater", true);
        ((ObjectNode) event.get("payload")).put("productId", product.toString())
                .put("quantityAfter", quantityAfter).put("addedLater", true);
        return event;
    }

    private void send(ObjectNode event) throws Exception {
        send(tenant, product, event.toString());
    }

    private void send(UUID owner, UUID item, String message) throws Exception {
        producer.send(STOCK_TOPIC, owner + ":" + item, message).get();
    }

    private void awaitQuantity(int quantity) throws Exception {
        Instant deadline = Instant.now().plusSeconds(20);
        while (ok(get(PRODUCTS)).path(0).path("quantity").asInt(-1) != quantity) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(50);
        }
    }

    private List<String> summaries(int expected) throws Exception {
        return readEvents(tenant, product, expected).stream().map(event -> event.get("payload"))
                .map(payload -> payload.get("status").asText() + " " + payload.get("quantity")).toList();
    }

    private List<JsonNode> readEvents(UUID owner, UUID item, int expected) throws Exception {
        List<JsonNode> events = new ArrayList<>();
        Instant deadline = Instant.now().plusSeconds(20);
        try (var consumer = new KafkaConsumer<>(Map.of(
                "bootstrap.servers", kafka.getBootstrapServers(), "group.id", UUID.randomUUID().toString(),
                "auto.offset.reset", "earliest", "metadata.max.age.ms", 500),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(THRESHOLD_TOPIC));
            while (events.size() < expected && Instant.now().isBefore(deadline)) {
                for (var message : consumer.poll(Duration.ofMillis(200))) {
                    if (message.key().equals(owner + ":" + item)) events.add(json.readTree(message.value()));
                }
            }
        }
        assertThat(events).hasSize(expected);
        return events;
    }

    private static Set<String> fields(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
