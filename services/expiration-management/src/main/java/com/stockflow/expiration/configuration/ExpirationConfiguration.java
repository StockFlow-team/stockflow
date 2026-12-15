package com.stockflow.expiration.configuration;

import com.stockflow.expiration.application.port.in.ExpirationUseCase;
import com.stockflow.expiration.application.port.out.BatchRepository;
import com.stockflow.expiration.application.port.out.ProductGateway;
import com.stockflow.expiration.application.service.ExpirationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class ExpirationConfiguration {
    @Bean
    Clock expirationClock(@Value("${stockflow.expiration.zone}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }

    @Bean
    ExpirationUseCase expirationService(BatchRepository repository, ProductGateway catalog, Clock clock) {
        return new ExpirationService(repository, catalog, clock);
    }
}
