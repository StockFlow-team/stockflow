package com.stockflow.notification.configuration;

import com.stockflow.notification.application.port.out.PendingMessages;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;

@Configuration
public class ObservabilityConfiguration {

    // The database is queried only when something reads the metrics.
    @Bean
    MeterBinder pendingMessagesGauge(PendingMessages pending) {
        return registry -> Gauge.builder("stockflow.pending.messages", pending, ObservabilityConfiguration::count)
                .description("Messages that are stored but not delivered yet")
                .tag("type", "delivery")
                .register(registry);
    }

    // Without its database the service still reports every other metric.
    private static double count(PendingMessages pending) {
        try {
            return pending.count();
        } catch (DataAccessException exception) {
            return Double.NaN;
        }
    }
}
