package com.stockflow.alert.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static com.stockflow.alert.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureObservability(tracing = false)
@TestPropertySource(properties = {
        "management.endpoints.web.exposure.include=health,prometheus",
        "spring.datasource.hikari.connection-timeout=1000"
})
class PendingMessagesGaugeTest extends AlertTestSupport {
    private static final String GAUGE = "stockflow_pending_messages{type=\"outbox\"} ";

    @Test
    void followsThePendingRowsAndSurvivesADatabaseFailure() throws Exception {
        assertThat(metrics()).contains(GAUGE + "0.0");

        change(tenant, UUID.randomUUID(), REACHED, 5);
        change(tenant, UUID.randomUUID(), REACHED, 5);
        assertThat(metrics()).contains(GAUGE + "2.0").doesNotContain(tenant.toString());

        jdbc.sql("""
                UPDATE outbox_messages SET published_at = now()
                WHERE id = (SELECT min(id) FROM outbox_messages WHERE published_at IS NULL)
                """).update();
        assertThat(metrics()).contains(GAUGE + "1.0");

        database.stop();
        assertThat(metrics()).contains(GAUGE + "NaN", "jvm_memory_used_bytes{");
    }

    private String metrics() throws Exception {
        return mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }
}
