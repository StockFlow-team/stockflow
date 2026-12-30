package com.stockflow.notification.adapter.in.messaging;

import com.stockflow.notification.domain.model.LowStockNotification;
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

/** Message defined by contracts/messages/notifications/send.v1.schema.json. */
record NotificationRequestMessage(
        @NotNull UUID messageId,
        @NotNull @Pattern(regexp = "notifications\\.send") String messageType,
        @NotNull @Min(1) @Max(1) Integer schemaVersion,
        @NotNull Instant occurredAt,
        @NotBlank String source,
        @NotNull UUID tenantId,
        @NotNull UUID correlationId,
        @NotNull @Valid Payload payload
) {
    record Payload(
            @NotNull UUID alertId,
            @NotNull @Pattern(regexp = "LOW_STOCK") String condition,
            @NotNull UUID productId,
            String productName,
            String productSku,
            @NotNull @Min(0) @Max(1_000_000_000_000L) Long quantity,
            @NotNull @Min(0) @Max(1_000_000_000) Integer threshold
    ) {}

    // The email shows this time, so it must be a plausible one.
    @AssertTrue
    boolean isOccurredAtWithinRange() {
        if (occurredAt == null) return true;
        int year = occurredAt.atOffset(ZoneOffset.UTC).getYear();
        return year >= 0 && year <= 9999;
    }

    // Only informative, so a value that cannot be stored is unknown instead of making the message invalid.
    private static String known(String value, int maxLength) {
        return value == null || value.isBlank() || value.length() > maxLength || value.indexOf('\0') >= 0
                ? null : value;
    }

    LowStockNotification toNotification() {
        return new LowStockNotification(messageId, tenantId, payload.alertId(), payload.productId(),
                known(payload.productName(), 150), known(payload.productSku(), 64),
                payload.quantity(), payload.threshold(), occurredAt);
    }
}
