package com.stockflow.monitoring.adapter.in.messaging;

import com.stockflow.monitoring.application.port.in.MonitoringUseCase.StockChange;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.UUID;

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

    // Only informative, so a value that cannot be stored is unknown instead of making the event invalid.
    private static String known(String value, int maxLength) {
        return value == null || value.isBlank() || value.length() > maxLength || value.indexOf('\0') >= 0
                ? null : value;
    }

    StockChange toStockChange() {
        return new StockChange(eventId, tenantId, correlationId, payload.productId(),
                known(payload.productName(), 150), known(payload.productSku(), 64), payload.quantityAfter());
    }
}
