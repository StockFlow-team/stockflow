package com.stockflow.monitoring.configuration;

import com.stockflow.monitoring.application.port.in.MonitoringUseCase;
import com.stockflow.monitoring.application.port.out.MonitoringRepository;
import com.stockflow.monitoring.application.port.out.ThresholdEvents;
import com.stockflow.monitoring.application.service.MonitoringService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class MonitoringConfiguration {
    @Bean
    MonitoringUseCase monitoringService(MonitoringRepository repository, ThresholdEvents events) {
        return new MonitoringService(repository, events, Clock.systemUTC());
    }
}
