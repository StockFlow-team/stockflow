package com.stockflow.replenishment.integration;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stockflow.replenishment.application.port.out.ReplenishmentRepository;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The path from the stock and threshold events on Kafka to a suggestion. */
@ExtendWith(OutputCaptureExtension.class)
class ProductEventsTest extends ReplenishmentTestSupport {
    private static final String STOCK = "inventory.stock-changed.v1";
    private static final String THRESHOLD = "monitoring.threshold-reached.v1";
    private static final Path CONTRACTS = Path.of("../../contracts/events");

    @Container
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.9.2");

    @DynamicPropertySource
    static void events(DynamicPropertyRegistry properties) {
        properties.add("stockflow.events.enabled", () -> true);
        properties.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired KafkaTemplate<String, String> producer;
    @MockitoSpyBean ReplenishmentRepository repository;

    @Test
    void turnsTheContractExamplesIntoASuggestion() throws Exception {
        var stock = example("inventory/stock-changed.v1.example.json");
        var threshold = example("monitoring/threshold-reached.v1.example.json");
        UUID owner = UUID.fromString(stock.get("tenantId").asText());
        assertThat(threshold.get("tenantId")).isEqualTo(stock.get("tenantId"));

        // The examples follow each other: 20 units, and later 5 with threshold 10.
        send(STOCK, stock);
        send(THRESHOLD, threshold);
        ((ObjectNode) stock.get("payload")).put("movementType", "OUT").put("quantity", 15).put("quantityAfter", 5);
        send(STOCK, stock.put("eventId", UUID.randomUUID().toString()));

        await(() -> summaries(owner).equals(List.of("PENDING 5/20 15")));
        var suggestion = call(get(SUGGESTIONS), owner, READ, 200).get(0);
        assertThat(suggestion.get("productId")).isEqualTo(stock.at("/payload/productId"));
        assertThat(suggestion.get("productName").asText()).isEqualTo("Ground coffee 250 g");
        assertThat(suggestion.get("productSku").asText()).isEqualTo("COFFEE-250");
        assertThat(suggestion.get("threshold").asInt()).isEqualTo(10);
    }

    @Test
    void opensOneSuggestionWhicheverTopicArrivesFirst() throws Exception {
        sendAndAwait(STOCK, stock(20));
        sendAndAwait(STOCK, stock(5));
        assertThat(summaries()).isEmpty();
        sendAndAwait(THRESHOLD, threshold("REACHED", 5));
        assertThat(summaries()).containsExactly("PENDING 5/20 15");

        sendAndAwait(THRESHOLD, threshold("CLEARED", 30));
        sendAndAwait(STOCK, stock(30));
        assertThat(summaries()).containsExactly("CLOSED 5/20 15");

        sendAndAwait(THRESHOLD, threshold("REACHED", 4));
        assertThat(summaries()).containsExactly("CLOSED 5/20 15");
        sendAndAwait(STOCK, stock(4));
        assertThat(summaries()).containsExactly("PENDING 4/20 16", "CLOSED 5/20 15");
    }

    @Test
    void usesTheQuantityOfAThresholdEventOnlyWhileNoneIsKnown() throws Exception {
        sendAndAwait(THRESHOLD, threshold("REACHED", 5));
        assertThat(summaries()).containsExactly("PENDING 5/20 15");
        sendAndAwait(STOCK, stock(7));
        assertThat(summaries()).containsExactly("PENDING 7/20 13");
        sendAndAwait(THRESHOLD, threshold("REACHED", 1));
        assertThat(summaries()).containsExactly("PENDING 7/20 13");
    }

    @Test
    void ignoresRepeatedEvents() throws Exception {
        var first = stock(5);
        var reached = threshold("REACHED", 5);
        sendAndAwait(STOCK, first);
        sendAndAwait(THRESHOLD, reached);
        sendAndAwait(STOCK, stock(3));
        send(STOCK, first);
        sendAndAwait(STOCK, marker());
        assertThat(summaries()).containsExactly("PENDING 3/20 17");

        sendAndAwait(THRESHOLD, threshold("CLEARED", 30));
        // Applying this one would open a second suggestion.
        send(THRESHOLD, reached);
        var last = threshold("CLEARED", 30);
        sendAndAwait(THRESHOLD, last);
        assertThat(summaries()).containsExactly("CLOSED 3/20 17");
    }

    @Test
    void acceptsEventsWithoutAUsableNameOrSku() throws Exception {
        var old = stock(5);
        payload(old).remove(List.of("productName", "productSku"));
        sendAndAwait(STOCK, old);
        var unusable = threshold("REACHED", 5);
        payload(unusable).put("productName", "x".repeat(151)).put("productSku", "S\0");
        sendAndAwait(THRESHOLD, unusable);
        var suggestion = ok(get(SUGGESTIONS)).get(0);
        assertThat(suggestion.get("productName").isNull()).isTrue();
        assertThat(suggestion.get("productSku").isNull()).isTrue();

        var longest = stock(4);
        payload(longest).put("productName", "x".repeat(150)).put("productSku", "S".repeat(64));
        sendAndAwait(STOCK, longest);
        var unknown = stock(3);
        payload(unknown).put("productName", " ").putNull("productSku");
        sendAndAwait(STOCK, unknown);
        suggestion = ok(get(SUGGESTIONS)).get(0);
        assertThat(suggestion.get("quantity").asInt()).isEqualTo(3);
        assertThat(suggestion.get("productName").asText()).isEqualTo("x".repeat(150));
        assertThat(suggestion.get("productSku").asText()).isEqualTo("S".repeat(64));
    }

    @Test
    void skipsInvalidMessagesOnceAndContinues(CapturedOutput output) throws Exception {
        List<Consumer<ObjectNode>> common = List.of(
                event -> event.remove("eventId"),
                event -> event.put("tenantId", "private-text"),
                event -> event.put("schemaVersion", 2),
                event -> event.put("eventType", "private-text"),
                event -> event.remove("payload"),
                event -> payload(event).remove("productId"));
        List<Consumer<ObjectNode>> stockOnly = List.of(
                event -> payload(event).put("quantityAfter", -1),
                event -> payload(event).put("quantityAfter", 1.5),
                event -> payload(event).put("movementType", "private-text"));
        List<Consumer<ObjectNode>> thresholdOnly = List.of(
                event -> payload(event).put("status", "private-text"),
                event -> payload(event).put("condition", "private-text"),
                event -> payload(event).put("threshold", 1_000_000_001));

        int sent = 0;
        for (String topic : List.of(STOCK, THRESHOLD)) {
            for (String malformed : new String[]{"{\"private-text", "null", "[]", null}) {
                producer.send(topic, tenant + ":" + product, malformed).get();
                sent++;
            }
            List<Consumer<ObjectNode>> changes = new ArrayList<>(common);
            changes.addAll(topic.equals(STOCK) ? stockOnly : thresholdOnly);
            for (var change : changes) {
                var event = topic.equals(STOCK) ? stock(1) : threshold("REACHED", 1);
                change.accept(event);
                producer.send(topic, tenant + ":" + product, event.toString()).get();
                sent++;
            }
        }
        sendAndAwait(STOCK, stock(9));
        sendAndAwait(THRESHOLD, threshold("REACHED", 9));

        assertThat(summaries()).containsExactly("PENDING 9/20 11");
        assertThat(output.toString().lines().filter(line -> line.contains("Skipped product event"))).hasSize(sent)
                .allMatch(line -> line.matches(".*(stock-changed|threshold-reached)\\.v1-\\d+@\\d+: .*"));
        assertThat(output).doesNotContain("private-text").doesNotContain("schemaVersion\"");
    }

    @Test
    void retriesADatabaseFailureWithoutLosingTheEvent(CapturedOutput output) throws Exception {
        sendAndAwait(STOCK, stock(5));
        // The stock is saved after the suggestion and the processed mark, so both must roll back.
        // ClassCastException is one that Spring Kafka would skip by default.
        doThrow(new DataAccessResourceFailureException("Simulated"), new ClassCastException("Simulated"))
                .doCallRealMethod().when(repository).saveStock(any(), any(), any());

        send(THRESHOLD, threshold("REACHED", 5));
        await(() -> output.toString().contains("failed on attempt 1"));
        assertThat(summaries()).isEmpty();

        sendAndAwait(STOCK, stock(4));
        assertThat(summaries()).containsExactly("PENDING 4/20 16");
        assertThat(output.toString().lines().filter(line -> line.contains("will be retried"))).hasSize(2);
        assertThat(output).doesNotContain("\tat ").doesNotContain("schemaVersion");
    }

    private ObjectNode example(String path) throws Exception {
        return (ObjectNode) json.readTree(CONTRACTS.resolve(path).toFile());
    }

    private static ObjectNode payload(ObjectNode event) {
        return (ObjectNode) event.get("payload");
    }

    /** A contract example for this test's product, with one field that the contract does not have yet. */
    private ObjectNode event(String path) throws Exception {
        var event = example(path);
        event.put("eventId", UUID.randomUUID().toString()).put("tenantId", tenant.toString()).put("addedLater", true);
        payload(event).put("productId", product.toString()).put("addedLater", true);
        return event;
    }

    private ObjectNode stock(int quantityAfter) throws Exception {
        var event = event("inventory/stock-changed.v1.example.json");
        payload(event).put("quantityAfter", quantityAfter);
        return event;
    }

    private ObjectNode threshold(String status, int quantity) throws Exception {
        var event = event("monitoring/threshold-reached.v1.example.json");
        payload(event).put("status", status).put("quantity", quantity);
        return event;
    }

    /** Goes to the partition of this test's product but describes another one. */
    private ObjectNode marker() throws Exception {
        var event = stock(100);
        payload(event).put("productId", UUID.randomUUID().toString());
        return event;
    }

    private void send(String topic, ObjectNode event) throws Exception {
        producer.send(topic, tenant + ":" + product, event.toString()).get();
    }

    /** There is no order between the topics, so a test that needs one waits for each event. */
    private void sendAndAwait(String topic, ObjectNode event) throws Exception {
        send(topic, event);
        UUID id = UUID.fromString(event.get("eventId").asText());
        await(() -> jdbc.sql("SELECT count(*) FROM processed_events WHERE event_id = :id").param("id", id)
                .query(Long.class).single() == 1);
    }
}
