package com.stockflow.notification.configuration;

import com.stockflow.notification.application.port.in.NotificationUseCase;
import com.stockflow.notification.application.port.out.DeliveryRepository;
import com.stockflow.notification.application.port.out.EmailSender;
import com.stockflow.notification.application.port.out.SettingsRepository;
import com.stockflow.notification.application.service.NotificationService;
import com.stockflow.notification.domain.model.RetryPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

@Configuration
public class NotificationConfiguration {
    @Bean
    NotificationUseCase notificationService(SettingsRepository settings, DeliveryRepository deliveries,
                                            EmailSender emails,
                                            @Value("${stockflow.delivery.retry-delays}") List<Duration> delays) {
        return new NotificationService(settings, deliveries, emails, new RetryPolicy(delays), Clock.systemUTC());
    }
}
