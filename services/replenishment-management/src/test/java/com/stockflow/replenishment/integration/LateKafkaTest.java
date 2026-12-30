package com.stockflow.replenishment.integration;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The service starts before Kafka and consumes by itself once Kafka is there. */
class LateKafkaTest extends ReplenishmentTestSupport {
    private static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.9.2");

    @DynamicPropertySource
    static void events(DynamicPropertyRegistry properties) throws Exception {
        int port;
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        kafka.setPortBindings(List.of(port + ":9092"));
        properties.add("stockflow.events.enabled", () -> true);
        properties.add("stockflow.events.consumer-check-interval-ms", () -> 200);
        properties.add("spring.kafka.bootstrap-servers", () -> "localhost:" + port);
    }

    @Autowired KafkaTemplate<String, String> producer;

    @Test
    void consumesOnceKafkaStarts() throws Exception {
        assertThat(ok(get(SUGGESTIONS)).size()).isZero();
        try (kafka) {
            kafka.start();
            var event = (ObjectNode) json.readTree(
                    Path.of("../../contracts/events/monitoring/threshold-reached.v1.example.json").toFile());
            event.put("tenantId", tenant.toString());
            producer.send("monitoring.threshold-reached.v1", tenant + ":" + product, event.toString()).get();
            await(() -> summaries().equals(List.of("PENDING 5/20 15")));
        }
    }
}
