package com.stockflow.replenishment.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The default configuration, which QA also uses. Metrics are on, so only the exposure keeps them private. */
@AutoConfigureObservability(tracing = false)
class MetricsNotExposedTest extends ReplenishmentTestSupport {

    @Test
    void metricsDoNotExistByDefault() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env").with(jwt())).andExpect(status().isForbidden());
    }
}
