package com.stockflow.inventory.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.test.context.TestPropertySource;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The default configuration, which QA also uses. Metrics are on, so only the exposure keeps them private. */
@AutoConfigureObservability(tracing = false)
@TestPropertySource(properties = "stockflow.events.publish-interval-ms=3600000")
class MetricsNotExposedTest extends StockEventTestSupport {

    @Test
    void metricsDoNotExistByDefault() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/env").with(jwt())).andExpect(status().isForbidden());
    }
}
