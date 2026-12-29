package com.stockflow.inventory.adapter.out.messaging;

import com.stockflow.inventory.domain.model.StockMovement;

import java.util.UUID;

/**
 * Message defined by contracts/events/inventory/stock-changed.v1.schema.json.
 */
record StockChangedEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        String source,
        UUID tenantId,
        UUID correlationId,
        Payload payload
) {

    static final String TOPIC = "inventory.stock-changed.v1";

    record Payload(
            UUID movementId,
            UUID productId,
            String movementType,
            long quantity,
            long quantityAfter
    ) {
    }

    static StockChangedEvent from(StockMovement movement) {

        return new StockChangedEvent(
                UUID.randomUUID(),
                "inventory.stock-changed",
                1,
                movement.createdAt().toString(),
                "inventory-management",
                movement.tenantId(),
                movement.movementId(),
                new Payload(
                        movement.movementId(),
                        movement.productId(),
                        movement.type().name(),
                        movement.quantity(),
                        movement.quantityAfter()
                )
        );
    }

    // One key per product keeps its events in a single, ordered partition.
    String key() {
        return tenantId + ":" + payload.productId();
    }
}
