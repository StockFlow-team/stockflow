package com.stockflow.inventory.adapter.out.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.stockflow.inventory.domain.model.CatalogProduct;
import com.stockflow.inventory.domain.model.StockMovement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;

@Component
public class OutboxEventWriter {

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public OutboxEventWriter(
            JdbcClient jdbc,
            ObjectMapper mapper
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    // MANDATORY: the event must commit or roll back with its movement.
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(StockMovement movement, CatalogProduct product) {

        StockChangedEvent event = StockChangedEvent.from(movement, product);

        jdbc.sql("""
                INSERT INTO outbox_events (
                    event_id,
                    tenant_id,
                    topic,
                    message_key,
                    payload,
                    created_at
                )
                VALUES (
                    :eventId,
                    :tenantId,
                    :topic,
                    :messageKey,
                    CAST(:payload AS JSONB),
                    :createdAt
                )
                """)
                .param("eventId", event.eventId())
                .param("tenantId", event.tenantId())
                .param("topic", StockChangedEvent.TOPIC)
                .param("messageKey", event.key())
                .param("payload", toJson(event))
                .param(
                        "createdAt",
                        movement.createdAt().atOffset(ZoneOffset.UTC)
                )
                .update();
    }

    private String toJson(StockChangedEvent event) {

        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Could not serialize the stock event",
                    exception
            );
        }
    }
}
