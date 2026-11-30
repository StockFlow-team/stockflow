package com.stockflow.inventory.configuration;

import com.stockflow.inventory.application.port.in.InventoryUseCase;
import com.stockflow.inventory.application.port.out.InventoryRepository;
import com.stockflow.inventory.application.port.out.ProductGateway;
import com.stockflow.inventory.application.service.InventoryService;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class InventoryConfiguration {

    @Bean
    public Clock inventoryClock() {
        return Clock.systemUTC();
    }

    @Bean
    public InventoryUseCase inventoryUseCase(
            InventoryRepository repository,
            ProductGateway productGateway,
            Clock inventoryClock
    ) {

        return new InventoryService(
                repository,
                productGateway,
                inventoryClock
        );
    }
}
