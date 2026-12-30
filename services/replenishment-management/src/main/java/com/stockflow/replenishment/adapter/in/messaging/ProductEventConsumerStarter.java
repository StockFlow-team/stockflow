package com.stockflow.replenishment.adapter.in.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Starts the consumer once Kafka can be reached. Creating a consumer fails when the
 * broker name does not resolve, and that must not stop the application.
 */
@Component
@ConditionalOnProperty(name = "stockflow.events.enabled", havingValue = "true")
public class ProductEventConsumerStarter {
    private static final Logger log = LoggerFactory.getLogger(ProductEventConsumerStarter.class);

    private final KafkaListenerEndpointRegistry registry;

    public ProductEventConsumerStarter(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @Scheduled(fixedDelayString = "${stockflow.events.consumer-check-interval-ms}")
    public void startIfStopped() {
        var container = registry.getListenerContainer(ProductEventListener.CONTAINER_ID);

        // isRunning() stays true after a failed start, so ask for the actual consumer.
        if (container == null || container.isChildRunning()) return;
        try {
            container.stop();
            container.start();
        } catch (RuntimeException exception) {
            log.warn("Product event consumer could not start and will be retried: {}",
                    NestedExceptionUtils.getMostSpecificCause(exception).toString());
        }
    }
}
