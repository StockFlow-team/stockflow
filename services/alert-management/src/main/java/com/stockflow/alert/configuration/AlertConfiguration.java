package com.stockflow.alert.configuration;

import com.stockflow.alert.application.port.in.AlertUseCase;
import com.stockflow.alert.application.port.out.AlertRepository;
import com.stockflow.alert.application.port.out.NotificationRequests;
import com.stockflow.alert.application.service.AlertService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class AlertConfiguration {
    @Bean
    AlertUseCase alertService(AlertRepository repository, NotificationRequests notifications) {
        return new AlertService(repository, notifications, Clock.systemUTC());
    }
}
