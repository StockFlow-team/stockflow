package com.stockflow.notification.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stockflow.notification.adapter.in.messaging.NotificationRequestListener;
import com.stockflow.notification.application.port.out.DeliveryRepository;
import com.stockflow.notification.application.port.out.EmailSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The path from a request on RabbitMQ to an email in Mailpit and its recorded result. */
@ExtendWith(OutputCaptureExtension.class)
class NotificationDeliveryTest extends NotificationTestSupport {
    private static final String QUEUE = "notifications.send";
    private static final String DEAD_QUEUE = "notifications.dead";

    @Container
    static final RabbitMQContainer rabbitmq = new RabbitMQContainer(
            DockerImageName.parse("rabbitmq:4.2.9-management-alpine"));

    // Its "chaos" mode makes the SMTP server fail on demand.
    @Container
    static final GenericContainer<?> mailpit = new GenericContainer<>("ghcr.io/axllent/mailpit:v1.33.1")
            .withEnv("MP_ENABLE_CHAOS", "true").withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/readyz").forPort(8025));

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry properties) {
        properties.add("stockflow.events.enabled", () -> true);
        properties.add("spring.rabbitmq.host", rabbitmq::getHost);
        properties.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
        properties.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        properties.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
        properties.add("spring.mail.host", mailpit::getHost);
        properties.add("spring.mail.port", () -> mailpit.getMappedPort(1025));
    }

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired RabbitTemplate rabbit;
    @Autowired NotificationRequestListener listener;
    @MockitoSpyBean EmailSender emails;
    @MockitoSpyBean DeliveryRepository deliveries;

    @AfterEach
    void repairMailServer() throws Exception {
        failWith(0);
    }

    @Test
    void sendsOneEmailAndRecordsIt(CapturedOutput output) throws Exception {
        configure(recipient, true);
        var request = request(5);
        payload(request).put("productName", "Café molido 250 g");
        publish(request);

        var delivery = awaitDelivery(request, "SENT 1");
        assertThat(delivery.get("alertId")).isEqualTo(request.at("/payload/alertId"));
        assertThat(delivery.get("productId")).isEqualTo(request.at("/payload/productId"));
        assertThat(delivery.get("productName").asText()).isEqualTo("Café molido 250 g");
        assertThat(delivery.get("productSku").asText()).isEqualTo("COFFEE-250");
        assertThat(delivery.get("quantity").asInt()).isEqualTo(5);
        assertThat(delivery.get("threshold").asInt()).isEqualTo(10);
        assertThat(delivery.get("recipientEmail").asText()).isEqualTo(recipient);
        assertThat(delivery.get("lastError").isNull()).isTrue();
        assertThat(delivery.hasNonNull("sentAt")).isTrue();

        var email = onlyEmail();
        assertThat(email.get("Subject").asText()).isEqualTo("StockFlow low stock: Café molido 250 g");
        assertThat(email.get("MessageID").asText()).isEqualTo(request.get("messageId").asText() + "@stockflow");
        assertThat(email.at("/From/Address").asText()).isEqualTo("notifications@stockflow.local");
        assertThat(email.get("HTML").asText()).isEmpty();
        assertThat(email.get("Text").asText().lines()).contains("Product: Café molido 250 g", "SKU: COFFEE-250",
                "Quantity: 5", "Threshold: 10", "Detected at: 2026-12-30 15:04:05 UTC");
        assertThat(mailpit("GET", "/api/v1/message/" + email.get("ID").asText() + "/headers", null)
                .at("/Content-Type/0").asText()).isEqualTo("text/plain; charset=UTF-8");
        assertThat(output).doesNotContain(recipient).doesNotContain("Quantity: 5");
    }

    @Test
    void ignoresARepeatedMessage() throws Exception {
        configure(recipient, true);
        var request = request(5);
        publish(request);
        publish(request);
        awaitDelivery(request, "SENT 1");
        publish(request);

        // Messages keep their order, so an unwanted email would arrive before this one.
        var last = request(4);
        publish(last);
        awaitDelivery(last, "SENT 1");
        assertThat(subjects()).hasSize(2);
        assertThat(delivery(request).get("attempts").asInt()).isOne();
        assertNoDeadMessages();
    }

    @Test
    void concurrentCopiesSendOneEmail() throws Exception {
        configure(recipient, true);
        var request = request(5);
        // The first attempt fails, and each one is slow enough for the copies to overlap.
        failWith(451);
        doAnswer(call -> {
            Thread.sleep(500);
            try {
                return call.callRealMethod();
            } finally {
                failWith(0);
            }
        }).when(emails).send(any());

        var message = message(request.toString());
        try (var threads = Executors.newFixedThreadPool(4)) {
            Callable<Void> copy = () -> {
                listener.onMessage(message);
                return null;
            };
            for (var result : threads.invokeAll(List.of(copy, copy, copy, copy))) result.get();
        }
        assertThat(delivery(request).get("status").asText()).isEqualTo("SENT");
        assertThat(delivery(request).get("attempts").asInt()).isEqualTo(2);
        verify(emails, times(2)).send(any());
        assertThat(subjects()).hasSize(1);
    }

    @Test
    void recoversFromATemporaryFailure(CapturedOutput output) throws Exception {
        configure(recipient, true);
        failWith(451);
        var request = request(5);
        publish(request);

        var pending = awaitDelivery(request, "PENDING 2");
        assertThat(pending.get("lastError").asText()).isEqualTo("The SMTP server answered with code 451");
        assertThat(pending.get("sentAt").isNull()).isTrue();
        failWith(0);

        await(() -> delivery(request).get("status").asText().equals("SENT"));
        assertThat(delivery(request).get("attempts").asInt()).isBetween(3, 5);
        assertThat(subjects()).hasSize(1);
        assertNoDeadMessages();
        assertThat(output).contains("failed on attempt 1 (PENDING): The SMTP server answered with code 451")
                .doesNotContain(recipient).doesNotContain("\tat ");
    }

    @Test
    void aFailedMessageCanReturnFromTheDeadQueue(CapturedOutput output) throws Exception {
        configure(recipient, true);
        failWith(550);
        var request = request(5);
        publish(request);

        assertThat(awaitDelivery(request, "FAILED 5").get("lastError").asText())
                .isEqualTo("The SMTP server answered with code 550");
        var dead = receiveDead();
        assertThat(json.readTree(dead.getBody())).isEqualTo(request);
        assertThat(output).contains("failed on attempt 5 (FAILED)").doesNotContain(recipient);
        assertThat(subjects()).isEmpty();

        // The failure persists, so the new round of attempts ends in the same place.
        clearInvocations(emails);
        rabbit.send(QUEUE, dead);
        dead = receiveDead();
        verify(emails, times(5)).send(any());
        assertThat(delivery(request).get("attempts").asInt()).isEqualTo(5);

        failWith(0);
        rabbit.send(QUEUE, dead);
        awaitDelivery(request, "SENT 1");
        assertThat(subjects()).hasSize(1);
        assertNoDeadMessages();
    }

    @Test
    void aRedeliveredMessageContinuesItsAttempts() throws Exception {
        configure(recipient, true);
        failWith(451);
        var request = request(5);
        // What a stopped instance leaves behind after three attempts.
        jdbc.sql("""
                INSERT INTO deliveries (id, tenant_id, alert_id, product_id, quantity, threshold, status, attempts,
                                        next_attempt_at, created_at, updated_at)
                VALUES (:id, :tenant, gen_random_uuid(), gen_random_uuid(), 5, 10, 'PENDING', 3,
                        now() + interval '1 second', now(), now())
                """).param("id", UUID.fromString(request.get("messageId").asText())).param("tenant", tenant).update();

        long start = System.nanoTime();
        publish(request);
        awaitDelivery(request, "FAILED 5");
        assertThat(System.nanoTime() - start).isGreaterThan(900_000_000L);
        verify(emails, times(2)).send(any());
        receiveDead();
    }

    @Test
    void skipsTenantsWithoutAnEnabledRecipient() throws Exception {
        var missing = request(1);
        publish(missing);
        awaitDelivery(missing, "SKIPPED 0");
        configure(recipient, false);
        var disabled = request(2);
        publish(disabled);
        assertThat(awaitDelivery(disabled, "SKIPPED 0").get("recipientEmail").isNull()).isTrue();

        // Enabling notifications later does not send the skipped ones, even if they arrive again.
        configure(recipient, true);
        publish(missing);
        publish(disabled);
        var last = request(3);
        publish(last);
        awaitDelivery(last, "SENT 1");
        assertThat(subjects()).hasSize(1);
        assertThat(ok(get(NOTIFICATIONS)).findValuesAsText("status")).containsExactly("SENT", "SKIPPED", "SKIPPED");
        assertNoDeadMessages();
    }

    @Test
    void invalidMessagesReachTheDeadQueueWithoutBlockingTheNext(CapturedOutput output) throws Exception {
        configure(recipient, true);
        List<String> invalid = new ArrayList<>(List.of("", "{\"private-text", "null", "[]"));
        List<Consumer<ObjectNode>> changes = List.of(
                request -> request.remove("messageId"),
                request -> request.put("tenantId", "private-text"),
                request -> request.put("schemaVersion", 2),
                request -> request.put("messageType", "private-text"),
                request -> request.put("occurredAt", "+999999-01-01T00:00:00Z"),
                request -> request.remove("payload"),
                request -> payload(request).remove("alertId"),
                request -> payload(request).put("condition", "private-text"),
                request -> payload(request).put("quantity", -1),
                request -> payload(request).put("quantity", 1_000_000_000_001L),
                request -> payload(request).put("threshold", 1.5));
        for (var change : changes) {
            var request = request(1);
            change.accept(request);
            invalid.add(request.toString());
        }
        for (String body : invalid) rabbit.send(QUEUE, message(body));
        // Neither the properties nor a wrong content type may stop the consumer.
        rabbit.send(QUEUE, MessageBuilder.withBody(new byte[]{0, 0, 0, 1}).setMessageId("private-text")
                .setContentType("application/x-java-serialized-object").build());

        var valid = request(9);
        publish(valid);
        awaitDelivery(valid, "SENT 1");

        for (String body : invalid) assertThat(new String(receiveDead().getBody(), StandardCharsets.UTF_8)).isEqualTo(body);
        receiveDead();
        assertNoDeadMessages();
        assertThat(ok(get(NOTIFICATIONS)).size()).isOne();
        assertThat(output.toString().lines().filter(line -> line.contains("Rejected notification request")))
                .hasSize(invalid.size() + 1);
        assertThat(output).doesNotContain("private-text").doesNotContain("schemaVersion\"").doesNotContain("\tat ");
    }

    @Test
    void aDatabaseFailureReturnsTheMessageToItsQueue(CapturedOutput output) throws Exception {
        configure(recipient, true);
        // More failures than the attempts of one round, first when registering and then when attempting.
        var failure = new DataAccessResourceFailureException("Simulated " + recipient);
        doThrow(failure, failure, failure).doCallRealMethod().when(deliveries).insertIfAbsent(any());
        doThrow(failure, failure, failure, failure).doCallRealMethod().when(deliveries).update(any(), any());

        long start = System.nanoTime();
        var request = request(5);
        publish(request);

        awaitDelivery(request, "SENT 1");
        // Seven waits of 200 milliseconds.
        assertThat(System.nanoTime() - start).isGreaterThan(1_300_000_000L);
        assertThat(subjects()).hasSize(1);
        assertNoDeadMessages();
        assertThat(output.toString().lines().filter(line -> line.contains("returns to the queue"))).hasSize(7);
        assertThat(output).doesNotContain(recipient).doesNotContain("\tat ");
    }

    @Test
    void anEmailWhoseResultCouldNotBeStoredIsNotSentAgain(CapturedOutput output) throws Exception {
        configure(recipient, true);
        // This check runs at the commit, when the email is already sent.
        jdbc.sql("""
                CREATE FUNCTION reject_sent() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'Simulated'; END $$
                """).update();
        jdbc.sql("""
                CREATE CONSTRAINT TRIGGER reject_sent AFTER UPDATE ON deliveries
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.status = 'SENT')
                EXECUTE FUNCTION reject_sent()
                """).update();
        var request = request(5);
        try {
            publish(request);
            await(() -> output.toString().lines().filter(line -> line.contains("returns to the queue")).count() >= 3);
            assertThat(delivery(request).get("status").asText()).isEqualTo("PENDING");
            assertThat(delivery(request).get("attempts").asInt()).isZero();
        } finally {
            jdbc.sql("DROP FUNCTION reject_sent() CASCADE").update();
        }
        awaitDelivery(request, "SENT 1");
        assertThat(subjects()).hasSize(1);
        assertNoDeadMessages();
    }

    @Test
    void acceptsMessagesWithoutAUsableNameOrSku() throws Exception {
        configure(recipient, true);
        var old = request(1);
        payload(old).remove(List.of("productName", "productSku"));
        var unusable = request(2);
        payload(unusable).put("productName", "x".repeat(151)).put("productSku", "S\0");
        var injection = request(3);
        payload(injection).put("productName", "Coffee\r\nBcc: other@example.com\r\n\r\nFalse body");
        for (var request : List.of(old, unusable, injection)) publish(request);

        awaitDelivery(injection, "SENT 1");
        String product = old.at("/payload/productId").asText();
        assertThat(subjects()).containsExactlyInAnyOrder("StockFlow low stock: " + product,
                "StockFlow low stock: " + product,
                "StockFlow low stock: Coffee Bcc: other@example.com False body");
        for (var request : List.of(old, unusable)) {
            assertThat(delivery(request).get("productName").isNull()).isTrue();
            assertThat(delivery(request).get("productSku").isNull()).isTrue();
        }
        assertThat(search("other@example.com")).isEmpty();
    }

    @Test
    void consumesAgainAfterTheBrokerReturns() throws Exception {
        configure(recipient, true);
        for (String action : List.of("stop_app", "start_app")) {
            var result = rabbitmq.execInContainer("rabbitmqctl", action);
            assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        }
        var request = request(5);
        await(() -> {
            try {
                publish(request);
                return true;
            } catch (RuntimeException exception) {
                return false;
            }
        });
        awaitDelivery(request, "SENT 1");
    }

    /** Makes the SMTP server reject every recipient with this code, or none with 0. */
    private void failWith(int code) throws Exception {
        mailpit("PUT", "/api/v1/chaos", code == 0 ? "{}"
                : "{\"Recipient\":{\"ErrorCode\":%d,\"Probability\":100}}".formatted(code));
    }

    private JsonNode mailpit(String method, String path, String body) throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create("http://%s:%d%s".formatted(
                        mailpit.getHost(), mailpit.getMappedPort(8025), path)))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)).build(), BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private List<JsonNode> search(String address) throws Exception {
        List<JsonNode> found = new ArrayList<>();
        mailpit("GET", "/api/v1/search?query=addressed:" + address, null).get("messages").forEach(found::add);
        return found;
    }

    private List<String> subjects() throws Exception {
        return search(recipient).stream().map(email -> email.get("Subject").asText()).toList();
    }

    private JsonNode onlyEmail() throws Exception {
        var found = search(recipient);
        assertThat(found).hasSize(1);
        return mailpit("GET", "/api/v1/message/" + found.getFirst().get("ID").asText(), null);
    }

    private static Message message(String body) {
        return MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                .setContentType("application/json").setMessageId(UUID.randomUUID().toString()).build();
    }

    private void publish(ObjectNode request) {
        rabbit.send(QUEUE, message(request.toString()));
    }

    private Message receiveDead() {
        var message = rabbit.receive(DEAD_QUEUE, 10_000);
        assertThat(message).isNotNull();
        return message;
    }

    private void assertNoDeadMessages() {
        assertThat(rabbit.receive(DEAD_QUEUE, 300)).isNull();
    }
}
