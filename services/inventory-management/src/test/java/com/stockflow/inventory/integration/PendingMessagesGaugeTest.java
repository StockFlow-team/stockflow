package com.stockflow.inventory.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureObservability(tracing = false)
@TestPropertySource(properties = {
        "management.endpoints.web.exposure.include=health,info,prometheus",
        "spring.datasource.hikari.connection-timeout=1000",
        "stockflow.events.publish-interval-ms=3600000"
})
class PendingMessagesGaugeTest extends StockEventTestSupport {
    private static final String GAUGE = "stockflow_pending_messages{type=\"outbox\"} ";

    private final UUID tenant = UUID.randomUUID();

    @Test
    void followsThePendingRowsAndSurvivesADatabaseFailure() throws Exception {
        assertThat(metrics()).contains(GAUGE + "0.0");

        register(tenant, UUID.randomUUID(), UUID.randomUUID(), "IN", 20).andExpect(status().isCreated());
        register(tenant, UUID.randomUUID(), UUID.randomUUID(), "IN", 20).andExpect(status().isCreated());
        assertThat(metrics()).contains(GAUGE + "2.0").doesNotContain(tenant.toString());

        jdbc.sql("""
                UPDATE outbox_events SET published_at = now()
                WHERE id = (SELECT min(id) FROM outbox_events WHERE published_at IS NULL)
                """).update();
        assertThat(metrics()).contains(GAUGE + "1.0");

        postgres.stop();
        assertThat(metrics()).contains(GAUGE + "NaN", "jvm_memory_used_bytes{");
    }

    private String metrics() throws Exception {
        return mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }
}
