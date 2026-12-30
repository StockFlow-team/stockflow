package com.stockflow.alert.adapter.out.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(name = "stockflow.events.enabled", havingValue = "true")
public class OutboxMessagePublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxMessagePublisher.class);

    private static final int BATCH_SIZE = 50;
    private static final int CONFIRM_TIMEOUT_SECONDS = 5;
    private static final String DEFAULT_EXCHANGE = "";

    // "outbox" in ASCII. Any value works if all instances share it.
    private static final long LOCK_KEY = 0x6F7574626F78L;

    private final JdbcClient jdbc;
    private final RabbitTemplate rabbit;

    public OutboxMessagePublisher(JdbcClient jdbc, RabbitTemplate rabbit) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
    }

    /**
     * Sends pending messages in order. A failure ends the run normally, so the
     * rows confirmed before it are committed as published.
     */
    @Scheduled(
            initialDelayString = "${stockflow.events.publish-interval-ms}",
            fixedDelayString = "${stockflow.events.publish-interval-ms}"
    )
    @Transactional
    public void publishPending() {
        // Two instances publishing at once would break the order.
        if (!acquireLock()) return;

        for (PendingMessage message : findPending()) {
            var problem = send(message);
            if (problem.isPresent()) {
                log.warn("Message {} was not published and will be retried: {}", message.messageId(), problem.get());
                return;
            }
            markPublished(message);
        }
    }

    private boolean acquireLock() {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(:lockKey)")
                .param("lockKey", LOCK_KEY).query(Boolean.class).single();
    }

    private List<PendingMessage> findPending() {
        return jdbc.sql("""
                SELECT id, message_id, queue, payload FROM outbox_messages
                WHERE published_at IS NULL ORDER BY id LIMIT :batchSize
                """)
                .param("batchSize", BATCH_SIZE)
                .query((row, index) -> new PendingMessage(row.getLong("id"),
                        row.getObject("message_id", UUID.class), row.getString("queue"), row.getString("payload")))
                .list();
    }

    /** Returns why the message was not sent, without its payload, or empty when the broker confirmed it. */
    private Optional<String> send(PendingMessage pending) {
        String id = pending.messageId().toString();
        var message = MessageBuilder.withBody(pending.payload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(id)
                .build();
        var correlation = new CorrelationData(id);
        try {
            rabbit.send(DEFAULT_EXCHANGE, pending.queue(), message, correlation);
            var confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            // The broker confirms an unroutable message too, right after returning it.
            if (correlation.getReturned() != null) return Optional.of("no queue received it");
            return confirm.isAck() ? Optional.empty() : Optional.of("not confirmed: " + confirm.getReason());

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return Optional.of("interrupted");

        } catch (TimeoutException exception) {
            return Optional.of("no confirmation within " + CONFIRM_TIMEOUT_SECONDS + " seconds");

        // RuntimeException covers a broker that cannot be reached.
        // Letting it escape would roll back the rows already confirmed.
        } catch (ExecutionException | RuntimeException exception) {
            return Optional.of(NestedExceptionUtils.getMostSpecificCause(exception).toString());
        }
    }

    private void markPublished(PendingMessage message) {
        jdbc.sql("UPDATE outbox_messages SET published_at = clock_timestamp() WHERE id = :id")
                .param("id", message.id()).update();
    }

    private record PendingMessage(long id, UUID messageId, String queue, String payload) {}
}
