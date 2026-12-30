package com.stockflow.inventory.application.service;

import com.stockflow.inventory.application.port.in.InventoryUseCase;
import com.stockflow.inventory.application.port.out.InventoryRepository;
import com.stockflow.inventory.application.port.out.ProductGateway;
import com.stockflow.inventory.domain.exception.InventoryException;
import com.stockflow.inventory.domain.model.*;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class InventoryService implements InventoryUseCase {

    private final InventoryRepository repository;
    private final ProductGateway productGateway;
    private final Clock clock;

    public InventoryService(
            InventoryRepository repository,
            ProductGateway productGateway,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository);
        this.productGateway = Objects.requireNonNull(productGateway);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public MovementResult register(
            UUID tenantId,
            MovementCommand command
    ) {

        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(command);

        var existing = repository.findMovement(
                tenantId,
                command.movementId()
        );

        if (existing.isPresent()) {
            return MovementResult.replay(
                    existing.get(),
                    command
            );
        }

        CatalogProduct product = productGateway.find(
                tenantId,
                command.productId()
        );

        if (!product.active() && command.type() == MovementType.IN) {
            throw new InventoryException(
                    InventoryException.Code.INACTIVE_PRODUCT,
                    "Inactive products cannot receive new stock"
            );
        }

        return repository.applyMovement(
                tenantId,
                command,
                product,
                clock.instant().truncatedTo(ChronoUnit.MICROS)
        );
    }

    @Override
    public InventoryItem find(
            UUID tenantId,
            UUID productId
    ) {
        return repository.findItem(tenantId, productId)
                .orElseThrow(() -> new InventoryException(
                        InventoryException.Code.INVENTORY_NOT_FOUND,
                        "Inventory item was not found"
                ));
    }

    @Override
    public List<InventoryItem> list(
            UUID tenantId,
            long maxQuantity,
            int limit,
            int offset
    ) {

        validatePagination(limit, offset);

        if (maxQuantity < 0
                || maxQuantity > InventoryItem.MAX_STOCK) {

            throw new IllegalArgumentException(
                    "Invalid maximum quantity"
            );
        }

        return repository.findAll(
                tenantId,
                maxQuantity,
                limit,
                offset
        );
    }

    @Override
    public List<StockMovement> history(
            UUID tenantId,
            UUID productId,
            int limit,
            int offset
    ) {

        validatePagination(limit, offset);

        return repository.findHistory(
                tenantId,
                productId,
                limit,
                offset
        );
    }

    private void validatePagination(int limit, int offset) {

        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException(
                    "Limit must be between 1 and 100"
            );
        }

        if (offset < 0 || offset > 10000) {
            throw new IllegalArgumentException(
                    "Offset must be between 0 and 10000"
            );
        }
    }
}
