package com.stockflow.notification.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

import java.net.ServerSocket;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The service starts before RabbitMQ, and its SMTP server never exists. */
@TestPropertySource(properties = {"stockflow.events.enabled=true", "spring.mail.host=smtp.invalid"})
@ExtendWith(OutputCaptureExtension.class)
class ServersUnavailableTest extends NotificationTestSupport {
    private static final RabbitMQContainer rabbitmq = new RabbitMQContainer(
            DockerImageName.parse("rabbitmq:4.2.9-management-alpine"));

    @DynamicPropertySource
    static void broker(DynamicPropertyRegistry properties) throws Exception {
        int port;
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        rabbitmq.setPortBindings(List.of(port + ":5672"));
        properties.add("spring.rabbitmq.port", () -> port);
        properties.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        properties.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
    }

    @Autowired RabbitTemplate rabbit;

    @Test
    void servesRequestsMeanwhileAndConsumesOnceTheBrokerStarts(CapturedOutput output) throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        assertThat(configure(recipient, true).get("enabled").asBoolean()).isTrue();
        assertThat(ok(get(NOTIFICATIONS)).size()).isZero();
        await(() -> output.toString().lines().filter(line -> line.contains("Consumer raised exception")).count() >= 2);
        assertThat(output).doesNotContain("\tat ");

        try (rabbitmq) {
            rabbitmq.start();
            // Only the service declares the queue, so this waits for its consumer.
            await(() -> {
                var result = rabbitmq.execInContainer("rabbitmqctl", "-q", "list_queues", "name", "consumers");
                return result.getStdout().lines().anyMatch(line -> line.matches("notifications\\.send\\s+1"));
            });

            var request = request(5);
            rabbit.send("notifications.send", MessageBuilder.withBody(request.toString().getBytes()).build());
            assertThat(awaitDelivery(request, "FAILED 5").get("lastError").asText())
                    .isEqualTo("The email could not be sent (MailConnectException)");
            assertThat(rabbit.receive("notifications.dead", 10_000)).isNotNull();
            mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        }
    }
}
