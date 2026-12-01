package com.stockflow.inventory.domain.model;

import java.util.UUID;

public record MovementCommand(
        UUID movementId,
        UUID productId,
        MovementType type,
        long quantity
) {

    public static final long MAX_MOVEMENT_QUANTITY =
            1_000_000_000L;

    public MovementCommand {

        if (movementId == null) {
            throw new IllegalArgumentException(
                    "Movement ID is required"
            );
        }

        if (productId == null) {
            throw new IllegalArgumentException(
                    "Product ID is required"
            );
        }

        if (type == null) {
            throw new IllegalArgumentException(
                    "Movement type is required"
            );
        }

        if (quantity <= 0
                || quantity > MAX_MOVEMENT_QUANTITY) {

            throw new IllegalArgumentException(
                    "Movement quantity must be between 1 and 1000000000"
            );
        }
    }
}
