package com.stockflow.notification.integration;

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
class PendingMessagesGaugeTest extends NotificationTestSupport {
    private static final String GAUGE = "stockflow_pending_messages{type=\"delivery\"} ";

    @Test
    void followsThePendingRowsAndSurvivesADatabaseFailure() throws Exception {
        assertThat(metrics()).contains(GAUGE + "0.0");

        jdbc.sql("""
                INSERT INTO deliveries (id, tenant_id, alert_id, product_id, quantity, threshold, status, attempts,
                                        next_attempt_at, created_at, updated_at)
                SELECT gen_random_uuid(), :tenant, gen_random_uuid(), gen_random_uuid(), 5, 10, 'PENDING', 0,
                       now(), now(), now() FROM generate_series(1, 2)
                """).param("tenant", tenant).update();
        assertThat(metrics()).contains(GAUGE + "2.0").doesNotContain(tenant.toString());

        jdbc.sql("""
                UPDATE deliveries SET status = 'SKIPPED', next_attempt_at = NULL
                WHERE id = (SELECT id FROM deliveries WHERE status = 'PENDING' LIMIT 1)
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
