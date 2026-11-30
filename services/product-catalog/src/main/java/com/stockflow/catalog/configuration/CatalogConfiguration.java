
package com.stockflow.catalog.configuration;

import com.stockflow.catalog.application.port.in.ProductUseCase;
import com.stockflow.catalog.application.port.out.ProductRepository;
import com.stockflow.catalog.application.service.ProductService;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class CatalogConfiguration {

    @Bean
    public Clock catalogClock() {
        return Clock.systemUTC();
    }

    @Bean
    public ProductUseCase productUseCase(
            ProductRepository repository,
            Clock catalogClock
    ) {
        return new ProductService(
                repository,
                catalogClock
        );
    }
}
