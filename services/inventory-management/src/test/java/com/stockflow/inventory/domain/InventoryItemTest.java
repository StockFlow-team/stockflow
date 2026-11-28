
package com.stockflow.inventory.domain;

import com.stockflow.inventory.domain.exception.InventoryException;
import com.stockflow.inventory.domain.model.*;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class InventoryItemTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();

    private final Instant now =
            Instant.parse("2026-01-01T12:00:00Z");

    private MovementCommand movement(
            MovementType type,
            long quantity
    ) {

        return new MovementCommand(
                UUID.randomUUID(),
                productId,
                type,
                quantity
        );
    }

    @Test
    void shouldIncreaseStock() {

        InventoryItem item = InventoryItem.empty(
                tenantId,
                productId,
                now
        );

        InventoryItem updated = item.apply(
                movement(MovementType.IN, 100),
                now
        );

        assertThat(updated.quantity()).isEqualTo(100);
        assertThat(item.quantity()).isZero();
    }

    @Test
    void shouldDecreaseStock() {

        InventoryItem item = new InventoryItem(
                tenantId,
                productId,
                100,
                now
        );

        InventoryItem updated = item.apply(
                movement(MovementType.OUT, 40),
                now
        );

        assertThat(updated.quantity()).isEqualTo(60);
    }

    @Test
    void shouldAllowStockToReachZero() {

        InventoryItem item = new InventoryItem(
                tenantId,
                productId,
                10,
                now
        );

        assertThat(
                item.apply(
                        movement(MovementType.OUT, 10),
                        now
                ).quantity()
        ).isZero();
    }

    @Test
    void shouldRejectInsufficientStock() {

        InventoryItem item = new InventoryItem(
                tenantId,
                productId,
                10,
                now
        );

        assertThatThrownBy(() ->
                item.apply(
                        movement(MovementType.OUT, 11),
                        now
                )
        )
                .isInstanceOf(InventoryException.class)
                .hasMessageContaining("Insufficient stock");

        assertThat(item.quantity()).isEqualTo(10);
    }

    @Test
    void shouldRejectInvalidMovementQuantity() {

        assertThatThrownBy(() ->
                movement(MovementType.IN, 0)
        ).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() ->
                movement(MovementType.OUT, -10)
        ).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectStockOverflow() {

        InventoryItem item = new InventoryItem(
                tenantId,
                productId,
                InventoryItem.MAX_STOCK,
                now
        );

        assertThatThrownBy(() ->
                item.apply(
                        movement(MovementType.IN, 1),
                        now
                )
        ).isInstanceOf(InventoryException.class);
    }

    @Test
    void shouldRejectMovementForDifferentProduct() {

        InventoryItem item = InventoryItem.empty(
                tenantId,
                productId,
                now
        );

        MovementCommand command = new MovementCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                MovementType.IN,
                10
        );

        assertThatThrownBy(() ->
                item.apply(command, now)
        ).isInstanceOf(IllegalArgumentException.class);
    }
}
