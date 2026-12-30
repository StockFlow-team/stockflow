package com.stockflow.replenishment.configuration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.KafkaUtils;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.ExponentialBackOff;

import java.util.Map;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "stockflow.events.enabled", havingValue = "true")
public class EventConfiguration {
    private static final Logger log = LoggerFactory.getLogger(EventConfiguration.class);

    // Retries every failure without limit: an event is never skipped or lost.
    @Bean
    DefaultErrorHandler productEventErrorHandler() {
        var backOff = new ExponentialBackOff(500, 2);
        backOff.setMaxInterval(10_000);

        var handler = new DefaultErrorHandler(backOff);
        // By default some exceptions are fatal and their record would be skipped.
        handler.setClassifications(Map.of(), true);
        // One short warning per attempt instead of a stack trace.
        handler.setLogLevel(KafkaException.Level.DEBUG);
        handler.setRetryListeners((record, exception, attempt) ->
                log.warn("Product event {} failed on attempt {} and will be retried: {}", KafkaUtils.format(record),
                        attempt, NestedExceptionUtils.getMostSpecificCause(exception).toString()));
        return handler;
    }
}
