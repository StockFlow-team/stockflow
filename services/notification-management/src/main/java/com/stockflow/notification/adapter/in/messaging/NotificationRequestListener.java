package com.stockflow.notification.adapter.in.messaging;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stockflow.notification.application.port.in.NotificationUseCase;
import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.DeliveryStatus;
import com.stockflow.notification.domain.model.LowStockNotification;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Processes one message until its result is stored. Returning acknowledges the message,
 * and the two AMQP exceptions send it to the dead-letter queue or back to its queue.
 */
@Component
@ConditionalOnProperty(name = "stockflow.events.enabled", havingValue = "true")
public class NotificationRequestListener implements MessageListener {
    private static final Logger log = LoggerFactory.getLogger(NotificationRequestListener.class);

    // The contract requires ignoring unknown fields, unlike the REST mapper.
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    private final NotificationUseCase service;
    private final Validator validator;
    private final Duration requeueDelay;
    private final CountDownLatch stopping = new CountDownLatch(1);

    public NotificationRequestListener(NotificationUseCase service, Validator validator,
                                       @Value("${stockflow.delivery.requeue-delay}") Duration requeueDelay) {
        this.service = service;
        this.validator = validator;
        this.requeueDelay = requeueDelay;
    }

    @Override
    public void onMessage(Message message) {
        var request = read(message);
        if (deliver(request).status() == DeliveryStatus.FAILED) {
            throw new AmqpRejectAndDontRequeueException("The attempts are exhausted");
        }
    }

    /** Ends the current wait, so a stopping service returns its message at once. */
    @EventListener(ContextClosedEvent.class)
    void stop() {
        stopping.countDown();
    }

    private Delivery deliver(LowStockNotification request) {
        try {
            var delivery = service.receive(request);
            while (delivery.status() == DeliveryStatus.PENDING) {
                pause(Duration.between(Instant.now(), delivery.nextAttemptAt()));
                int before = delivery.attempts();
                delivery = service.attempt(request);
                if (delivery.status() != DeliveryStatus.SENT && delivery.attempts() > before) {
                    log.warn("Notification {} failed on attempt {} ({}): {}", delivery.id(), delivery.attempts(),
                            delivery.status(), delivery.lastError());
                }
            }
            return delivery;
        } catch (ImmediateRequeueAmqpException stopped) {
            throw stopped;

        // Mail failures are part of the delivery, so this is the database. It says nothing
        // about the email: the message returns to the queue and no attempt is counted.
        // The text of a database error can contain the recipient, so only its type is logged.
        } catch (RuntimeException exception) {
            log.warn("Notification {} could not be processed and returns to the queue: {}", request.messageId(),
                    NestedExceptionUtils.getMostSpecificCause(exception).getClass().getSimpleName());
            pause(requeueDelay);
            throw new ImmediateRequeueAmqpException("The result could not be stored");
        }
    }

    private void pause(Duration duration) {
        try {
            if (!stopping.await(duration.toNanos(), TimeUnit.NANOSECONDS)) return;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        throw new ImmediateRequeueAmqpException("The service is stopping");
    }

    // Retrying cannot fix an invalid message, so it goes to the dead-letter queue. The payload is never logged.
    private LowStockNotification read(Message message) {
        String problem;
        try {
            var request = MAPPER.readValue(message.getBody(), NotificationRequestMessage.class);
            if (request == null) {
                problem = "empty message";
            } else {
                var violations = validator.validate(request);
                if (violations.isEmpty()) return request.toNotification();
                problem = "invalid " + violations.stream()
                        .map(violation -> violation.getPropertyPath().toString()).sorted().distinct().toList();
            }
        } catch (IOException exception) {
            problem = "malformed JSON or wrong field type";
        }
        log.warn("Rejected notification request {}: {}", identifier(message), problem);
        throw new AmqpRejectAndDontRequeueException("Invalid message");
    }

    /** The AMQP property, which the sender controls, only when it is a UUID as the contract requires. */
    private static String identifier(Message message) {
        try {
            return UUID.fromString(message.getMessageProperties().getMessageId()).toString();
        } catch (RuntimeException exception) {
            return "without a valid ID";
        }
    }
}
