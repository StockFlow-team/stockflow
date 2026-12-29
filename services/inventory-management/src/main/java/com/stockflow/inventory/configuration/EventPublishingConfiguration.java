package com.stockflow.inventory.configuration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(
        name = "stockflow.events.enabled",
        havingValue = "true"
)
public class EventPublishingConfiguration {

    // Replaces the default listener, which logs the payload of failed sends.
    @Bean
    public ProducerListener<Object, Object> silentProducerListener() {
        return new ProducerListener<>() {
        };
    }
}
