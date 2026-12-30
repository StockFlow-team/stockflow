package com.stockflow.inventory.application.port.out;

import com.stockflow.inventory.domain.model.CatalogProduct;
import com.stockflow.inventory.domain.model.InventoryItem;
import com.stockflow.inventory.domain.model.MovementCommand;
import com.stockflow.inventory.domain.model.MovementResult;
import com.stockflow.inventory.domain.model.StockMovement;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InventoryRepository {

    Optional<StockMovement> findMovement(
            UUID tenantId,
            UUID movementId
    );

    MovementResult applyMovement(
            UUID tenantId,
            MovementCommand command,
            CatalogProduct product,
            Instant now
    );

    Optional<InventoryItem> findItem(
            UUID tenantId,
            UUID productId
    );

    List<InventoryItem> findAll(
            UUID tenantId,
            long maxQuantity,
            int limit,
            int offset
    );

    List<StockMovement> findHistory(
            UUID tenantId,
            UUID productId,
            int limit,
            int offset
    );
}
