package com.stockflow.alert.adapter.in.messaging;

import com.stockflow.alert.application.port.in.AlertUseCase.ThresholdChange;
import com.stockflow.alert.domain.model.AlertCondition;
import com.stockflow.alert.domain.model.ThresholdStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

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

    // PostgreSQL cannot store every Instant, and that failure would be retried forever.
    @AssertTrue
    boolean isOccurredAtWithinRange() {
        if (occurredAt == null) return true;
        int year = occurredAt.atOffset(ZoneOffset.UTC).getYear();
        return year >= 0 && year <= 9999;
    }

    // Only informative, so a value that cannot be stored is unknown instead of making the event invalid.
    private static String known(String value, int maxLength) {
        return value == null || value.isBlank() || value.length() > maxLength || value.indexOf('\0') >= 0
                ? null : value;
    }

    ThresholdChange toThresholdChange() {
        return new ThresholdChange(eventId, tenantId, correlationId, payload.productId(),
                known(payload.productName(), 150), known(payload.productSku(), 64),
                AlertCondition.valueOf(payload.condition()), ThresholdStatus.valueOf(payload.status()),
                payload.quantity(), payload.threshold(), occurredAt);
    }
}
