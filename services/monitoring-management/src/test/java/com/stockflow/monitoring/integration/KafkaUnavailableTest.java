package com.stockflow.monitoring.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = {
        "stockflow.events.enabled=true",
        "stockflow.events.consumer-check-interval-ms=200",
        "spring.kafka.bootstrap-servers=kafka.invalid:9092"
})
@ExtendWith(OutputCaptureExtension.class)
class KafkaUnavailableTest extends MonitoringTestSupport {

    @Test
    void startsAndServesRequestsWhileKafkaCannotBeResolved(CapturedOutput output) throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        assertThat(ok(save(SETTINGS, 5)).get("lowStockThreshold").asInt()).isEqualTo(5);
        assertThat(ok(get(PRODUCTS)).size()).isZero();

        // It keeps trying, with one line per failed attempt.
        Instant deadline = Instant.now().plusSeconds(20);
        while (output.toString().lines().filter(line -> line.contains("consumer could not start")).count() < 3) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(50);
        }
        assertThat(output).doesNotContain("\tat ");
    }
}
