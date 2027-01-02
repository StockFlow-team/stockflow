package com.stockflow.inventory.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exposes the metrics as the local stack does. It exposes env too, which only the security rules can stop then. */
@AutoConfigureObservability(tracing = false)
@TestPropertySource(properties = {
        "management.endpoints.web.exposure.include=health,info,prometheus,env",
        "stockflow.events.publish-interval-ms=3600000"
})
class MetricsEndpointTest extends StockEventTestSupport {

    @Test
    void servesMetricsWithoutATokenAndNothingElse() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

        String metrics = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // The buckets are what makes p95 possible.
        assertThat(metrics).contains("http_server_requests_seconds_bucket{", "jvm_memory_used_bytes{",
                "hikaricp_connections_active{");

        mockMvc.perform(post("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/env").with(jwt())).andExpect(status().isForbidden());
    }
}
