package com.stockflow.replenishment.configuration;

import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase;
import com.stockflow.replenishment.application.port.out.ReplenishmentRepository;
import com.stockflow.replenishment.application.service.ReplenishmentService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ReplenishmentConfiguration {
    @Bean
    ReplenishmentUseCase replenishmentService(ReplenishmentRepository repository) {
        return new ReplenishmentService(repository, Clock.systemUTC());
    }
}
