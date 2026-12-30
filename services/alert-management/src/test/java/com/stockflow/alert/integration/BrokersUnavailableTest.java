package com.stockflow.alert.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import static com.stockflow.alert.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = {
        "stockflow.events.enabled=true",
        "stockflow.events.publish-interval-ms=200",
        "stockflow.events.consumer-check-interval-ms=200",
        "spring.kafka.bootstrap-servers=kafka.invalid:9092",
        "spring.rabbitmq.host=rabbitmq.invalid"
})
@ExtendWith(OutputCaptureExtension.class)
class BrokersUnavailableTest extends AlertTestSupport {

    @Test
    void startsAndServesRequestsWhileNeitherBrokerCanBeResolved(CapturedOutput output) throws Exception {
        change(tenant, product, REACHED, 5);

        // Both keep trying, with one line per failed attempt.
        for (String warning : new String[]{"consumer could not start", "was not published"}) {
            await(() -> output.toString().lines().filter(line -> line.contains(warning)).count() >= 3);
        }
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        String id = ok(get(ALERTS)).get(0).get("id").asText();
        assertThat(ok(acknowledge(id)).get("status").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(requests(tenant, true)).isOne();
        assertThat(output).doesNotContain("\tat ").doesNotContain("schemaVersion");
    }
}
