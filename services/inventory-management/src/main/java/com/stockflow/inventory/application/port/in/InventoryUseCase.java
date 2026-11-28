package com.stockflow.inventory.application.port.in;

import com.stockflow.inventory.domain.model.InventoryItem;
import com.stockflow.inventory.domain.model.MovementCommand;
import com.stockflow.inventory.domain.model.MovementResult;
import com.stockflow.inventory.domain.model.StockMovement;

import java.util.List;
import java.util.UUID;

public interface InventoryUseCase {

    MovementResult register(
            UUID tenantId,
            MovementCommand command
    );

    InventoryItem find(
            UUID tenantId,
            UUID productId
    );

    List<InventoryItem> list(
            UUID tenantId,
            long maxQuantity,
            int limit,
            int offset
    );

    List<StockMovement> history(
            UUID tenantId,
            UUID productId,
            int limit,
            int offset
    );
}
