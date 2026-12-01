package com.stockflow.inventory.adapter.in.rest;

import com.stockflow.inventory.domain.model.MovementType;
import com.stockflow.inventory.domain.model.StockMovement;

import java.time.Instant;
import java.util.UUID;

public record MovementResponse(
        UUID movementId,
        UUID tenantId,
        UUID productId,
        MovementType type,
        long quantity,
        long quantityAfter,
        Instant createdAt
) {

    public static MovementResponse from(
            StockMovement movement
    ) {

        return new MovementResponse(
                movement.movementId(),
                movement.tenantId(),
                movement.productId(),
                movement.type(),
                movement.quantity(),
                movement.quantityAfter(),
                movement.createdAt()
        );
    }
}
