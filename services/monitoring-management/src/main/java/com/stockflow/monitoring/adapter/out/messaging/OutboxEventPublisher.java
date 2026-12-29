package com.stockflow.monitoring.adapter.out.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

@Component
@ConditionalOnProperty(
        name = "stockflow.events.enabled",
        havingValue = "true"
)
public class OutboxEventPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(OutboxEventPublisher.class);

    private static final int BATCH_SIZE = 50;

    // "outbox" in ASCII. Any value works if all instances share it.
    private static final long LOCK_KEY = 0x6F7574626F78L;

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;

    public OutboxEventPublisher(
            JdbcClient jdbc,
            KafkaTemplate<String, String> kafka
    ) {
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    /**
     * Sends pending events in order. A failure ends the run normally, so the
     * rows acknowledged before it are committed as published.
     */
    @Scheduled(
            initialDelayString = "${stockflow.events.publish-interval-ms}",
            fixedDelayString = "${stockflow.events.publish-interval-ms}"
    )
    @Transactional
    public void publishPending() {

        // Two instances publishing at once would break the order.
        if (!acquireLock()) {
            return;
        }

        for (PendingEvent event : findPending()) {

            if (!send(event)) {
                return;
            }

            markPublished(event);
        }
    }

    private boolean acquireLock() {

        return jdbc.sql("SELECT pg_try_advisory_xact_lock(:lockKey)")
                .param("lockKey", LOCK_KEY)
                .query(Boolean.class)
                .single();
    }

    private List<PendingEvent> findPending() {

        return jdbc.sql("""
                SELECT id, event_id, topic, message_key, payload
                FROM outbox_events
                WHERE published_at IS NULL
                ORDER BY id
                LIMIT :batchSize
                """)
                .param("batchSize", BATCH_SIZE)
                .query((rs, rowNum) -> new PendingEvent(
                        rs.getLong("id"),
                        rs.getObject("event_id", UUID.class),
                        rs.getString("topic"),
                        rs.getString("message_key"),
                        rs.getString("payload")
                ))
                .list();
    }

    // The wait is bounded by the producer's max.block and delivery timeouts.
    private boolean send(PendingEvent event) {

        try {
            kafka.send(event.topic(), event.key(), event.payload()).get();
            return true;

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;

        // RuntimeException covers a producer that cannot even be created.
        // Letting it escape would roll back the rows already acknowledged.
        } catch (ExecutionException | RuntimeException exception) {
            log.warn(
                    "Event {} was not published and will be retried: {}",
                    event.eventId(),
                    rootCause(exception)
            );
            return false;
        }
    }

    private void markPublished(PendingEvent event) {

        jdbc.sql("""
                UPDATE outbox_events
                SET published_at = clock_timestamp()
                WHERE id = :id
                """)
                .param("id", event.id())
                .update();
    }

    // The producer exceptions name the topic and the cause, never the payload.
    private static String rootCause(Exception exception) {

        Throwable cause = exception;

        while (cause.getCause() != null) {
            cause = cause.getCause();
        }

        return cause.toString();
    }

    private record PendingEvent(
            long id,
            UUID eventId,
            String topic,
            String key,
            String payload
    ) {
    }
}
