package com.stockflow.alert.domain.model;

import com.stockflow.alert.domain.exception.AlertResolvedException;

import java.time.Instant;
import java.util.UUID;

/**
 * One low-stock episode of a product. Quantity and threshold are those of its detection.
 * A transition that changes nothing returns the same instance.
 */
public record Alert(UUID id, UUID tenantId, UUID productId, AlertCondition condition, AlertStatus status,
                    long quantity, int threshold, Instant openedAt, Instant acknowledgedAt, String acknowledgedBy,
                    Instant resolvedAt, Instant updatedAt) {

    public static Alert open(UUID tenantId, UUID productId, AlertCondition condition, long quantity, int threshold,
                             Instant openedAt, Instant now) {
        return new Alert(UUID.randomUUID(), tenantId, productId, condition, AlertStatus.OPEN,
                quantity, threshold, openedAt, null, null, null, now);
    }

    public Alert acknowledge(String user, Instant now) {
        return switch (status) {
            case OPEN -> new Alert(id, tenantId, productId, condition, AlertStatus.ACKNOWLEDGED,
                    quantity, threshold, openedAt, now, user, null, now);
            case ACKNOWLEDGED -> this;
            case RESOLVED -> throw new AlertResolvedException();
        };
    }

    /** Keeps who acknowledged the alert, if anyone did. */
    public Alert resolve(Instant recoveredAt, Instant now) {
        return switch (status) {
            case OPEN, ACKNOWLEDGED -> new Alert(id, tenantId, productId, condition, AlertStatus.RESOLVED,
                    quantity, threshold, openedAt, acknowledgedAt, acknowledgedBy, recoveredAt, now);
            case RESOLVED -> this;
        };
    }
}
