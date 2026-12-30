package com.stockflow.alert.configuration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.boot.autoconfigure.amqp.RabbitTemplateCustomizer;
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
    public static final String NOTIFICATIONS_QUEUE = "notifications.send";
    public static final String DEAD_NOTIFICATIONS_QUEUE = "notifications.dead";

    private static final Logger log = LoggerFactory.getLogger(EventConfiguration.class);

    // Both queues are declared on each new connection. contracts/messages/README.md
    // documents their arguments: RabbitMQ rejects a declaration with different ones.
    @Bean
    Queue notificationsQueue() {
        return QueueBuilder.durable(NOTIFICATIONS_QUEUE)
                .deadLetterExchange("").deadLetterRoutingKey(DEAD_NOTIFICATIONS_QUEUE).build();
    }

    @Bean
    Queue deadNotificationsQueue() {
        return QueueBuilder.durable(DEAD_NOTIFICATIONS_QUEUE).build();
    }

    // OutboxMessagePublisher reports returned messages. Without a callback, Spring warns about each one too.
    @Bean
    RabbitTemplateCustomizer silentReturnsCallback() {
        return template -> template.setReturnsCallback(returned -> {});
    }

    // Retries every failure without limit: a threshold event is never skipped or lost.
    @Bean
    DefaultErrorHandler thresholdEventErrorHandler() {
        var backOff = new ExponentialBackOff(500, 2);
        backOff.setMaxInterval(10_000);

        var handler = new DefaultErrorHandler(backOff);
        // By default some exceptions are fatal and their record would be skipped.
        handler.setClassifications(Map.of(), true);
        // One short warning per attempt instead of a stack trace.
        handler.setLogLevel(KafkaException.Level.DEBUG);
        handler.setRetryListeners((record, exception, attempt) ->
                log.warn("Threshold event {} failed on attempt {} and will be retried: {}", KafkaUtils.format(record),
                        attempt, NestedExceptionUtils.getMostSpecificCause(exception).toString()));
        return handler;
    }
}
