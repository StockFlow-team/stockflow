package com.stockflow.monitoring.adapter.out.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockflow.monitoring.application.port.out.ThresholdEvents;
import com.stockflow.monitoring.domain.model.ThresholdCrossing;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;

@Component
public class OutboxEventWriter implements ThresholdEvents {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public OutboxEventWriter(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    // MANDATORY: the event must commit or roll back with the state change.
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(ThresholdCrossing crossing) {
        var event = ThresholdReachedEvent.from(crossing);
        jdbc.sql("""
                INSERT INTO outbox_events (event_id, tenant_id, topic, message_key, payload, created_at)
                VALUES (:event, :tenant, :topic, :key, CAST(:payload AS JSONB), :now)
                """)
                .param("event", event.eventId()).param("tenant", event.tenantId())
                .param("topic", ThresholdReachedEvent.TOPIC).param("key", event.key())
                .param("payload", toJson(event))
                .param("now", crossing.occurredAt().atOffset(ZoneOffset.UTC)).update();
    }

    private String toJson(ThresholdReachedEvent event) {
        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize the threshold event", exception);
        }
    }
}
