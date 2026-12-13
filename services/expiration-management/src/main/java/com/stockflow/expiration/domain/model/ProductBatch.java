package com.stockflow.expiration.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ProductBatch(
        UUID id, UUID tenantId, UUID productId, BatchDetails details,
        Instant closedAt, Instant createdAt, Instant updatedAt
) {
    public ExpirationStatus status(ExpirationWindow window) {
        return closedAt != null ? ExpirationStatus.CLOSED : window.classify(details.expiresOn());
    }
}
