package com.stockflow.replenishment.adapter.in.messaging;

import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase.StockChange;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.UUID;

import static com.stockflow.replenishment.adapter.in.messaging.OptionalText.MAX_NAME_LENGTH;
import static com.stockflow.replenishment.adapter.in.messaging.OptionalText.MAX_SKU_LENGTH;
import static com.stockflow.replenishment.adapter.in.messaging.OptionalText.known;

/** Message defined by contracts/events/inventory/stock-changed.v1.schema.json. */
record StockChangedMessage(
        @NotNull UUID eventId,
        @NotNull @Pattern(regexp = "inventory\\.stock-changed") String eventType,
        @NotNull @Min(1) @Max(1) Integer schemaVersion,
        @NotNull Instant occurredAt,
        @NotBlank String source,
        @NotNull UUID tenantId,
        @NotNull UUID correlationId,
        @NotNull @Valid Payload payload
) {
    record Payload(
            @NotNull UUID movementId,
            @NotNull UUID productId,
            String productName,
            String productSku,
            @NotNull @Pattern(regexp = "IN|OUT") String movementType,
            @NotNull @Min(1) @Max(1_000_000_000L) Long quantity,
            @NotNull @Min(0) @Max(1_000_000_000_000L) Long quantityAfter
    ) {}

    StockChange toStockChange() {
        return new StockChange(eventId, tenantId, payload.productId(),
                known(payload.productName(), MAX_NAME_LENGTH), known(payload.productSku(), MAX_SKU_LENGTH),
                payload.quantityAfter());
    }
}
