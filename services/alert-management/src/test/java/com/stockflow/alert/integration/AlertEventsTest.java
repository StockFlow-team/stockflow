package com.stockflow.alert.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stockflow.alert.application.port.out.AlertRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

import static com.stockflow.alert.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The path from a threshold event on Kafka to a notification request on RabbitMQ. */
@ExtendWith(OutputCaptureExtension.class)
class AlertEventsTest extends AlertTestSupport {
    private static final String TOPIC = "monitoring.threshold-reached.v1";
    private static final String QUEUE = "notifications.send";
    private static final Path CONTRACTS = Path.of("../../contracts");

    @Container
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.9.2");

    @Container
    static final RabbitMQContainer rabbitmq = new RabbitMQContainer(
            DockerImageName.parse("rabbitmq:4.2.9-management-alpine"));

    @DynamicPropertySource
    static void events(DynamicPropertyRegistry properties) {
        properties.add("stockflow.events.enabled", () -> true);
        properties.add("stockflow.events.publish-interval-ms", () -> 200);
        properties.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        properties.add("spring.rabbitmq.host", rabbitmq::getHost);
        properties.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
        properties.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        properties.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
    }

    @Autowired KafkaTemplate<String, String> producer;
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;
    @Autowired List<Queue> queues;
    @MockitoSpyBean AlertRepository repository;

    @Test
    void turnsTheContractExampleIntoAnAlertAndANotificationRequest() throws Exception {
        var event = example("events/monitoring/threshold-reached.v1.example.json");
        UUID owner = UUID.fromString(event.get("tenantId").asText());

        send(owner, event.toString());

        var message = receive(owner, 1).getFirst();
        var body = json.readTree(message.getBody());
        var alert = call(get(ALERTS), owner, READ, 200).get(0);
        var expected = example("messages/notifications/send.v1.example.json");
        assertThat(fields(body)).isEqualTo(fields(expected));
        assertThat(fields(body.get("payload"))).isEqualTo(fields(expected.get("payload")));

        // The two examples describe the same episode, so only the generated identifiers differ.
        expected.put("messageId", message.getMessageProperties().getMessageId());
        ((ObjectNode) expected.get("payload")).put("alertId", alert.get("id").asText());
        assertThat(body).isEqualTo(expected);
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);

        assertThat(alert.get("status").asText()).isEqualTo("OPEN");
        assertThat(alert.get("productId")).isEqualTo(event.at("/payload/productId"));
        assertThat(alert.get("quantity")).isEqualTo(event.at("/payload/quantity"));
        assertThat(alert.get("threshold")).isEqualTo(event.at("/payload/threshold"));
        assertThat(Instant.parse(alert.get("openedAt").asText()))
                .isEqualTo(Instant.parse(event.get("occurredAt").asText()));
    }

    @Test
    void acceptsEventsWithoutAUsableNameOrSku() throws Exception {
        var old = event("REACHED", 5);
        ((ObjectNode) old.get("payload")).remove(List.of("productName", "productSku"));
        send(old);
        send(event("CLEARED", 20));
        var unusable = event("REACHED", 4);
        ((ObjectNode) unusable.get("payload")).put("productName", "x".repeat(151)).put("productSku", "S\0");
        send(unusable);

        for (var message : receive(tenant, 2)) {
            assertThat(fields(json.readTree(message.getBody()).get("payload")))
                    .containsExactly("alertId", "condition", "productId", "quantity", "threshold");
        }
    }

    @Test
    void keepsOneAlertPerEpisode() throws Exception {
        send(event("REACHED", 5));
        send(event("REACHED", 4));
        var cleared = event("CLEARED", 20);
        send(cleared);
        send(event("REACHED", 3));

        // The last request arrives after any unwanted one.
        assertThat(quantities(receive(tenant, 2))).containsExactly(5, 3);
        assertThat(summaries()).containsExactly("OPEN 3", "RESOLVED 5");
        assertThat(Instant.parse(ok(get(ALERTS)).get(1).get("resolvedAt").asText()))
                .isEqualTo(Instant.parse(cleared.get("occurredAt").asText()));
        assertThat(requests(tenant, false)).isEqualTo(2);
    }

    @Test
    void ignoresARepeatedEvent() throws Exception {
        var first = event("REACHED", 5);
        send(first);
        send(event("CLEARED", 20));
        // Applying this one would open a second alert with quantity 5.
        send(first);
        send(event("REACHED", 3));

        assertThat(quantities(receive(tenant, 2))).containsExactly(5, 3);
        assertThat(summaries()).containsExactly("OPEN 3", "RESOLVED 5");
        assertThat(requests(tenant, false)).isEqualTo(2);
    }

    @Test
    void aRecoveryResolvesAnAcknowledgedAlertAndNothingElse() throws Exception {
        send(event("CLEARED", 20));
        send(event("REACHED", 5));
        receive(tenant, 1);
        assertThat(summaries()).containsExactly("OPEN 5");

        ok(acknowledge(ok(get(ALERTS)).get(0).get("id").asText()));
        send(event("CLEARED", 20));
        await(() -> summaries().equals(List.of("RESOLVED 5")));
        assertThat(ok(get(ALERTS)).get(0).get("acknowledgedBy").asText()).isEqualTo(USER);
        assertThat(requests(tenant, false)).isOne();
    }

    @Test
    void skipsInvalidMessagesOnceAndContinues(CapturedOutput output) throws Exception {
        List<String> invalid = new ArrayList<>(List.of("{\"private-text", "null", "[]"));
        List<Consumer<ObjectNode>> changes = List.of(
                event -> event.remove("eventId"),
                event -> event.put("tenantId", "private-text"),
                event -> event.put("schemaVersion", 2),
                event -> event.put("eventType", "private-text"),
                event -> event.put("occurredAt", "+999999-01-01T00:00:00Z"),
                event -> event.remove("payload"),
                event -> ((ObjectNode) event.get("payload")).remove("productId"),
                event -> ((ObjectNode) event.get("payload")).put("condition", "private-text"),
                event -> ((ObjectNode) event.get("payload")).put("status", "private-text"),
                event -> ((ObjectNode) event.get("payload")).put("quantity", 1_000_000_000_001L),
                event -> ((ObjectNode) event.get("payload")).put("threshold", -1),
                event -> ((ObjectNode) event.get("payload")).put("threshold", 1.5));
        for (var change : changes) {
            var event = event("REACHED", 1);
            change.accept(event);
            invalid.add(event.toString());
        }
        for (String message : invalid) send(tenant, message);
        send(tenant, null);

        send(event("REACHED", 9));

        assertThat(quantities(receive(tenant, 1))).containsExactly(9);
        assertThat(summaries()).containsExactly("OPEN 9");
        var skipped = output.toString().lines().filter(line -> line.contains("Skipped threshold event")).toList();
        assertThat(skipped).hasSize(invalid.size() + 1)
                .allMatch(line -> line.matches(".*monitoring\\.threshold-reached\\.v1-\\d+@\\d+: .*"));
        assertThat(output).doesNotContain("private-text").doesNotContain("threshold\"");
    }

    @Test
    void retriesATemporaryFailureWithoutLosingTheEvent(CapturedOutput output) throws Exception {
        // The alert is saved after the event is marked as processed, so that mark must roll back.
        // ClassCastException is one that Spring Kafka would skip by default.
        doThrow(new DataAccessResourceFailureException("Simulated"), new ClassCastException("Simulated"))
                .doCallRealMethod()
                .when(repository).insert(any());

        send(event("REACHED", 5));
        send(event("CLEARED", 20));
        send(event("REACHED", 3));

        assertThat(quantities(receive(tenant, 2))).containsExactly(5, 3);
        assertThat(summaries()).containsExactly("OPEN 3", "RESOLVED 5");
        assertThat(output.toString().lines().filter(line -> line.contains("will be retried"))).hasSize(2);
        assertThat(output).doesNotContain("\tat ").doesNotContain("schemaVersion");
    }

    @Test
    void leavesNoNotificationWhenTheAlertCannotBeSaved(CapturedOutput output) throws Exception {
        // This check runs at the commit, when the notification request is already in the outbox.
        jdbc.sql("""
                CREATE FUNCTION reject_alert() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'Simulated'; END $$
                """).update();
        jdbc.sql("""
                CREATE CONSTRAINT TRIGGER reject_alert AFTER INSERT ON alerts
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_alert()
                """).update();
        try {
            send(event("REACHED", 5));
            await(() -> output.toString().contains("failed on attempt 2"));
            assertThat(ok(get(ALERTS)).size()).isZero();
            assertThat(requests(tenant, false)).isZero();
        } finally {
            jdbc.sql("DROP FUNCTION reject_alert() CASCADE").update();
        }

        assertThat(quantities(receive(tenant, 1))).containsExactly(5);
        assertThat(summaries()).containsExactly("OPEN 5");
        assertThat(requests(tenant, false)).isOne();
    }

    @Test
    void sendsPendingRequestsInOrderAfterTheBrokerReturns(CapturedOutput output) throws Exception {
        rabbitmqctl("stop_app");
        try {
            openThreeAlerts();
            await(() -> output.toString().contains("was not published"));
            assertThat(requests(tenant, true)).isEqualTo(3);
        } finally {
            rabbitmqctl("start_app");
        }
        assertThat(quantities(receive(tenant, 3))).containsExactly(1, 2, 3);
        await(() -> requests(tenant, true) == 0);
    }

    @Test
    void keepsAnUnroutableRequestPending(CapturedOutput output) throws Exception {
        admin.deleteQueue(QUEUE);
        try {
            openThreeAlerts();
            await(() -> output.toString().contains("no queue received it"));
            assertThat(requests(tenant, true)).isEqualTo(3);
        } finally {
            for (var queue : queues) admin.declareQueue(queue);
        }
        assertThat(quantities(receive(tenant, 3))).containsExactly(1, 2, 3);
        await(() -> requests(tenant, true) == 0);
        assertThat(output).doesNotContain("schemaVersion").doesNotContain("Returned message");
    }

    @Test
    void keepsAnUnconfirmedRequestPending(CapturedOutput output) throws Exception {
        // Without memory for new messages, RabbitMQ stops reading from publishers and confirms nothing.
        rabbitmqctl("set_vm_memory_high_watermark", "0");
        try {
            openThreeAlerts();
            await(() -> output.toString().contains("no confirmation within 5 seconds"));
            assertThat(requests(tenant, true)).isEqualTo(3);
        } finally {
            rabbitmqctl("set_vm_memory_high_watermark", "0.6");
        }

        // The unconfirmed attempts arrive too, so duplicates are expected here.
        await(() -> requests(tenant, true) == 0);
        List<Integer> received = new ArrayList<>();
        Set<String> identifiers = new TreeSet<>();
        while (received.isEmpty() || received.getLast() != 3) {
            var message = receive(tenant, 1).getFirst();
            if (identifiers.add(message.getMessageProperties().getMessageId())) {
                received.addAll(quantities(List.of(message)));
            }
        }
        assertThat(received).containsExactly(1, 2, 3);
    }

    private void openThreeAlerts() {
        for (int quantity : List.of(1, 2, 3)) change(tenant, UUID.randomUUID(), REACHED, quantity);
    }

    private static void rabbitmqctl(String... arguments) throws Exception {
        var command = new ArrayList<>(List.of("rabbitmqctl"));
        command.addAll(List.of(arguments));
        var result = rabbitmq.execInContainer(command.toArray(String[]::new));
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }

    private ObjectNode example(String path) throws Exception {
        return (ObjectNode) json.readTree(CONTRACTS.resolve(path).toFile());
    }

    /** The contract example for this test's product, with one field that the contract does not have yet. */
    private ObjectNode event(String status, int quantity) throws Exception {
        var event = example("events/monitoring/threshold-reached.v1.example.json");
        event.put("eventId", UUID.randomUUID().toString()).put("tenantId", tenant.toString())
                .put("occurredAt", Instant.now().truncatedTo(ChronoUnit.MICROS).toString())
                .put("addedLater", true);
        ((ObjectNode) event.get("payload")).put("productId", product.toString())
                .put("status", status).put("quantity", quantity).put("addedLater", true);
        return event;
    }

    private void send(ObjectNode event) throws Exception {
        send(tenant, event.toString());
    }

    private void send(UUID owner, String message) throws Exception {
        producer.send(TOPIC, owner + ":" + product, message).get();
    }

    /** Takes messages from the queue. Those of earlier tests are ignored. */
    private List<Message> receive(UUID owner, int expected) throws Exception {
        List<Message> messages = new ArrayList<>();
        Instant deadline = Instant.now().plusSeconds(30);
        while (messages.size() < expected && Instant.now().isBefore(deadline)) {
            var message = rabbit.receive(QUEUE, 200);
            if (message != null && json.readTree(message.getBody()).get("tenantId").asText()
                    .equals(owner.toString())) messages.add(message);
        }
        assertThat(messages).hasSize(expected);
        return messages;
    }

    private List<Integer> quantities(List<Message> messages) throws Exception {
        List<Integer> quantities = new ArrayList<>();
        for (var message : messages) {
            quantities.add(json.readTree(message.getBody()).at("/payload/quantity").asInt());
        }
        return quantities;
    }

    private static Set<String> fields(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
