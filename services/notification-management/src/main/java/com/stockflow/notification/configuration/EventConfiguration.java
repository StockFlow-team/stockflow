package com.stockflow.notification.configuration;

import com.stockflow.notification.adapter.in.messaging.NotificationRequestListener;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "stockflow.events.enabled", havingValue = "true")
public class EventConfiguration {
    public static final String NOTIFICATIONS_QUEUE = "notifications.send";
    public static final String DEAD_NOTIFICATIONS_QUEUE = "notifications.dead";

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

    @Bean
    SimpleMessageListenerContainer notificationContainer(ConnectionFactory connections,
                                                         NotificationRequestListener listener) {
        var container = new SimpleMessageListenerContainer(connections);
        container.setQueueNames(NOTIFICATIONS_QUEUE);
        container.setMessageListener(listener);

        // One message at a time. The others stay in the queue, where another instance can take them.
        container.setConcurrentConsumers(1);
        container.setPrefetchCount(1);

        // By default the consumer gives up forever when the queue is missing
        // or the connection closes during login, as a starting broker does.
        container.setMissingQueuesFatal(false);
        container.setPossibleAuthenticationFailureFatal(false);

        // Each new connection already declares the queues. Doing it here too logs
        // a stack trace for every failed connection attempt during an outage.
        container.setAutoDeclare(false);

        // The listener already logs each failure in one line.
        container.setErrorHandler(exception -> {});
        return container;
    }
}
