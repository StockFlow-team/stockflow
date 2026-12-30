package com.stockflow.replenishment.adapter.in.messaging;

import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase.ThresholdChange;
import com.stockflow.replenishment.domain.model.ThresholdStatus;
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

/** Message defined by contracts/events/monitoring/threshold-reached.v1.schema.json. */
record ThresholdReachedMessage(
        @NotNull UUID eventId,
        @NotNull @Pattern(regexp = "monitoring\\.threshold-reached") String eventType,
        @NotNull @Min(1) @Max(1) Integer schemaVersion,
        @NotNull Instant occurredAt,
        @NotBlank String source,
        @NotNull UUID tenantId,
        @NotNull UUID correlationId,
        @NotNull @Valid Payload payload
) {
    record Payload(
            @NotNull UUID productId,
            String productName,
            String productSku,
            @NotNull @Pattern(regexp = "LOW_STOCK") String condition,
            @NotNull @Pattern(regexp = "REACHED|CLEARED") String status,
            @NotNull @Min(0) @Max(1_000_000_000_000L) Long quantity,
            @NotNull @Min(0) @Max(1_000_000_000) Integer threshold
    ) {}

    ThresholdChange toThresholdChange() {
        return new ThresholdChange(eventId, tenantId, payload.productId(),
                known(payload.productName(), MAX_NAME_LENGTH), known(payload.productSku(), MAX_SKU_LENGTH),
                ThresholdStatus.valueOf(payload.status()), payload.quantity(), payload.threshold());
    }
}
