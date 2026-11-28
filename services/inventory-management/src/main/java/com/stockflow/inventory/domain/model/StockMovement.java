package com.stockflow.inventory.domain.model;

import java.time.Instant;
import java.util.UUID;

public record StockMovement(
        UUID movementId,
        UUID tenantId,
        UUID productId,
        MovementType type,
        long quantity,
        long quantityAfter,
        Instant createdAt
) {

    public boolean matches(MovementCommand command) {
        return movementId.equals(command.movementId())
                && productId.equals(command.productId())
                && type == command.type()
                && quantity == command.quantity();
    }
}
