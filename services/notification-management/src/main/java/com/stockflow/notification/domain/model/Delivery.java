package com.stockflow.notification.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * The result of one notification request. Its ID is the messageId of the request.
 * The recipient is the one of the last attempt, and the last error stays after a later success.
 */
public record Delivery(UUID id, UUID tenantId, UUID alertId, UUID productId, String productName, String productSku,
                       long quantity, int threshold, String recipientEmail, DeliveryStatus status, int attempts,
                       Instant nextAttemptAt, String lastError, Instant createdAt, Instant updatedAt, Instant sentAt) {

    public static Delivery open(LowStockNotification request, Instant now) {
        return new Delivery(request.messageId(), request.tenantId(), request.alertId(), request.productId(),
                request.productName(), request.productSku(), request.quantity(), request.threshold(),
                null, DeliveryStatus.PENDING, 0, now, null, now, now, null);
    }

    public boolean isDue(Instant now) {
        return status == DeliveryStatus.PENDING && !now.isBefore(nextAttemptAt);
    }

    /** Starts a new round of attempts. */
    public Delivery restart(Instant now) {
        return with(recipientEmail, DeliveryStatus.PENDING, 0, now, lastError, now, null);
    }

    public Delivery sent(String recipient, Instant acceptedAt, Instant now) {
        return with(recipient, DeliveryStatus.SENT, attempts + 1, null, lastError, now, acceptedAt);
    }

    public Delivery skipped(Instant now) {
        return with(recipientEmail, DeliveryStatus.SKIPPED, attempts, null, lastError, now, null);
    }

    public Delivery attemptFailed(String recipient, String error, RetryPolicy policy, Instant now) {
        int failed = attempts + 1;
        return policy.delayAfter(failed)
                .map(delay -> with(recipient, DeliveryStatus.PENDING, failed, now.plus(delay), error, now, null))
                .orElseGet(() -> with(recipient, DeliveryStatus.FAILED, failed, null, error, now, null));
    }

    private Delivery with(String recipient, DeliveryStatus newStatus, int newAttempts, Instant next, String error,
                          Instant now, Instant sent) {
        return new Delivery(id, tenantId, alertId, productId, productName, productSku, quantity, threshold,
                recipient, newStatus, newAttempts, next, error, createdAt, now, sent);
    }
}
