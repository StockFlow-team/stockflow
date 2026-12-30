package com.stockflow.alert.adapter.in.messaging;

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
public class ThresholdConsumerStarter {
    private static final Logger log = LoggerFactory.getLogger(ThresholdConsumerStarter.class);

    private final KafkaListenerEndpointRegistry registry;

    public ThresholdConsumerStarter(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @Scheduled(fixedDelayString = "${stockflow.events.consumer-check-interval-ms}")
    public void startIfStopped() {
        var container = registry.getListenerContainer(ThresholdEventListener.CONTAINER_ID);

        // isRunning() stays true after a failed start, so ask for the actual consumer.
        if (container == null || container.isChildRunning()) return;
        try {
            container.stop();
            container.start();
        } catch (RuntimeException exception) {
            log.warn("Threshold event consumer could not start and will be retried: {}",
                    NestedExceptionUtils.getMostSpecificCause(exception).toString());
        }
    }
}
