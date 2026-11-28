package com.stockflow.inventory.domain.model;

import com.stockflow.inventory.domain.exception.InventoryException;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record InventoryItem(
        UUID tenantId,
        UUID productId,
        long quantity,
        Instant updatedAt
) {

    public static final long MAX_STOCK =
            1_000_000_000_000L;

    public InventoryItem {

        Objects.requireNonNull(
                tenantId,
                "Tenant ID is required"
        );

        Objects.requireNonNull(
                productId,
                "Product ID is required"
        );

        Objects.requireNonNull(
                updatedAt,
                "Update timestamp is required"
        );

        if (quantity < 0 || quantity > MAX_STOCK) {
            throw new IllegalArgumentException(
                    "Invalid inventory quantity"
            );
        }
    }

    public static InventoryItem empty(
            UUID tenantId,
            UUID productId,
            Instant now
    ) {
        return new InventoryItem(
                tenantId,
                productId,
                0,
                now
        );
    }

    public InventoryItem apply(
            MovementCommand command,
            Instant now
    ) {

        if (!productId.equals(command.productId())) {
            throw new IllegalArgumentException(
                    "Movement product does not match inventory item"
            );
        }

        long newQuantity;

        if (command.type() == MovementType.IN) {

            if (command.quantity() > MAX_STOCK - quantity) {
                throw new InventoryException(
                        InventoryException.Code.STOCK_LIMIT_EXCEEDED,
                        "Maximum inventory quantity exceeded"
                );
            }

            newQuantity = quantity + command.quantity();

        } else {

            if (command.quantity() > quantity) {
                throw new InventoryException(
                        InventoryException.Code.INSUFFICIENT_STOCK,
                        "Insufficient stock for this movement"
                );
            }

            newQuantity = quantity - command.quantity();
        }

        return new InventoryItem(
                tenantId,
                productId,
                newQuantity,
                now
        );
    }
}
