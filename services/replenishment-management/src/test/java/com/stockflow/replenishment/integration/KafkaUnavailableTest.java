package com.stockflow.replenishment.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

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
class KafkaUnavailableTest extends ReplenishmentTestSupport {

    @Test
    void startsAndServesRequestsWhileKafkaCannotBeResolved(CapturedOutput output) throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        assertThat(ok(save(SETTINGS, 5)).get("targetStock").asInt()).isEqualTo(5);
        assertThat(ok(get(SUGGESTIONS)).size()).isZero();

        // It keeps trying, with one line per failed attempt.
        await(() -> output.toString().lines().filter(line -> line.contains("consumer could not start")).count() >= 3);
        assertThat(output).doesNotContain("\tat ");
    }
}
