package com.stockflow.inventory.adapter.in.rest;

import com.stockflow.inventory.domain.model.InventoryItem;

import java.time.Instant;
import java.util.UUID;

public record InventoryItemResponse(
        UUID tenantId,
        UUID productId,
        long quantity,
        Instant updatedAt
) {

    public static InventoryItemResponse from(
            InventoryItem item
    ) {

        return new InventoryItemResponse(
                item.tenantId(),
                item.productId(),
                item.quantity(),
                item.updatedAt()
        );
    }
}
