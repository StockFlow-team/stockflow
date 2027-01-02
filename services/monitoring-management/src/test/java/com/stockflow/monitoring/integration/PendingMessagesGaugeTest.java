package com.stockflow.monitoring.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureObservability(tracing = false)
@TestPropertySource(properties = {
        "management.endpoints.web.exposure.include=health,prometheus",
        "spring.datasource.hikari.connection-timeout=1000"
})
class PendingMessagesGaugeTest extends MonitoringTestSupport {
    private static final String GAUGE = "stockflow_pending_messages{type=\"outbox\"} ";

    @Test
    void followsThePendingRowsAndSurvivesADatabaseFailure() throws Exception {
        assertThat(metrics()).contains(GAUGE + "0.0");

        jdbc.sql("""
                INSERT INTO outbox_events (event_id, tenant_id, topic, message_key, payload, created_at)
                SELECT gen_random_uuid(), :tenant, 'topic', 'key', '{}', now() FROM generate_series(1, 2)
                """).param("tenant", tenant).update();
        assertThat(metrics()).contains(GAUGE + "2.0").doesNotContain(tenant.toString());

        jdbc.sql("""
                UPDATE outbox_events SET published_at = now()
                WHERE id = (SELECT min(id) FROM outbox_events WHERE published_at IS NULL)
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
