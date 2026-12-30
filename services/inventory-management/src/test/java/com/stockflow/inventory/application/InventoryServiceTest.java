
package com.stockflow.inventory.application;

import com.stockflow.inventory.application.port.out.InventoryRepository;
import com.stockflow.inventory.application.port.out.ProductGateway;
import com.stockflow.inventory.application.service.InventoryService;

import com.stockflow.inventory.domain.exception.InventoryException;
import com.stockflow.inventory.domain.model.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InventoryServiceTest {

    private static final CatalogProduct PRODUCT =
            new CatalogProduct(true, "Coffee", "COFFEE-1");

    private InventoryRepository repository;
    private ProductGateway productGateway;
    private InventoryService service;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();
    private final UUID movementId = UUID.randomUUID();

    private final Instant now =
            Instant.parse("2026-01-01T12:00:00Z");

    private MovementCommand command;

    @BeforeEach
    void setUp() {

        repository = mock(InventoryRepository.class);
        productGateway = mock(ProductGateway.class);

        service = new InventoryService(
                repository,
                productGateway,
                Clock.fixed(now, ZoneOffset.UTC)
        );

        command = new MovementCommand(
                movementId,
                productId,
                MovementType.IN,
                100
        );
    }

    private StockMovement originalMovement() {

        return new StockMovement(
                movementId,
                tenantId,
                productId,
                MovementType.IN,
                100,
                100,
                now
        );
    }

    @Test
    void shouldValidateProductBeforeApplyingMovement() {

        when(repository.findMovement(tenantId, movementId))
                .thenReturn(Optional.empty());

        when(productGateway.find(tenantId, productId))
                .thenReturn(PRODUCT);

        when(repository.applyMovement(tenantId, command, PRODUCT, now))
                .thenReturn(
                        MovementResult.created(originalMovement())
                );

        MovementResult result =
                service.register(tenantId, command);

        assertThat(result.replayed()).isFalse();
        assertThat(result.movement().quantityAfter())
                .isEqualTo(100);

        var order = inOrder(repository, productGateway);

        order.verify(repository)
                .findMovement(tenantId, movementId);

        order.verify(productGateway)
                .find(tenantId, productId);

        order.verify(repository)
                .applyMovement(tenantId, command, PRODUCT, now);
    }

    @Test
    void shouldReplayMovementWithoutCallingProductCatalog() {

        when(repository.findMovement(tenantId, movementId))
                .thenReturn(Optional.of(originalMovement()));

        MovementResult result =
                service.register(tenantId, command);

        assertThat(result.replayed()).isTrue();

        verifyNoInteractions(productGateway);

        verify(repository, never())
                .applyMovement(any(), any(), any(), any());
    }

    @Test
    void shouldRejectIdempotencyConflict() {

        when(repository.findMovement(tenantId, movementId))
                .thenReturn(Optional.of(originalMovement()));

        MovementCommand modified = new MovementCommand(
                movementId,
                productId,
                MovementType.IN,
                200
        );

        assertThatThrownBy(() ->
                service.register(tenantId, modified)
        )
                .isInstanceOf(InventoryException.class)
                .hasMessageContaining("different data");

        verifyNoInteractions(productGateway);
    }

    @Test
    void shouldRejectNewStockForInactiveProduct() {

        when(repository.findMovement(tenantId, movementId))
                .thenReturn(Optional.empty());

        when(productGateway.find(tenantId, productId))
                .thenReturn(new CatalogProduct(false, null, null));

        assertThatThrownBy(() ->
                service.register(tenantId, command)
        )
                .isInstanceOf(InventoryException.class)
                .hasMessageContaining("Inactive products");

        verify(repository, never())
                .applyMovement(any(), any(), any(), any());
    }

    @Test
    void shouldNotWriteWhenProductCatalogIsUnavailable() {

        when(repository.findMovement(tenantId, movementId))
                .thenReturn(Optional.empty());

        when(productGateway.find(tenantId, productId))
                .thenThrow(
                        new InventoryException(
                                InventoryException.Code.CATALOG_UNAVAILABLE,
                                "Product Catalog unavailable"
                        )
                );

        assertThatThrownBy(() ->
                service.register(tenantId, command)
        ).isInstanceOf(InventoryException.class);

        verify(repository, never())
                .applyMovement(any(), any(), any(), any());
    }

    @Test
    void shouldRejectInvalidPagination() {

        assertThatThrownBy(() ->
                service.list(tenantId, 100, 101, 0)
        ).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(repository, productGateway);
    }
}
