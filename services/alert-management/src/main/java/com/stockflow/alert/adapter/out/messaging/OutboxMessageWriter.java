package com.stockflow.alert.adapter.out.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockflow.alert.application.port.out.NotificationRequests;
import com.stockflow.alert.configuration.EventConfiguration;
import com.stockflow.alert.domain.model.Alert;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

@Component
public class OutboxMessageWriter implements NotificationRequests {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public OutboxMessageWriter(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    // MANDATORY: the request must commit or roll back with the alert.
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(Alert alert, String productName, String productSku, UUID correlationId, Instant now) {
        var message = NotificationRequestMessage.from(alert, productName, productSku, correlationId);
        jdbc.sql("""
                INSERT INTO outbox_messages (message_id, tenant_id, queue, payload, created_at)
                VALUES (:message, :tenant, :queue, CAST(:payload AS JSONB), :now)
                """)
                .param("message", message.messageId()).param("tenant", message.tenantId())
                .param("queue", EventConfiguration.NOTIFICATIONS_QUEUE).param("payload", toJson(message))
                .param("now", now.atOffset(ZoneOffset.UTC)).update();
    }

    private String toJson(NotificationRequestMessage message) {
        try {
            return mapper.writeValueAsString(message);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize the notification request", exception);
        }
    }
}
