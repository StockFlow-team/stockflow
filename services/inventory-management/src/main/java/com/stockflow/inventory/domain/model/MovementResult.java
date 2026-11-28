package com.stockflow.inventory.domain.model;

import com.stockflow.inventory.domain.exception.InventoryException;

public record MovementResult(
        StockMovement movement,
        boolean replayed
) {

    public static MovementResult created(
            StockMovement movement
    ) {
        return new MovementResult(movement, false);
    }

    public static MovementResult replay(
            StockMovement movement,
            MovementCommand command
    ) {

        if (!movement.matches(command)) {
            throw new InventoryException(
                    InventoryException.Code.IDEMPOTENCY_CONFLICT,
                    "Movement ID was already used with different data"
            );
        }

        return new MovementResult(movement, true);
    }
}
