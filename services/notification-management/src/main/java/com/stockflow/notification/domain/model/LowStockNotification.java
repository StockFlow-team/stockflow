package com.stockflow.notification.domain.model;

import java.time.Instant;
import java.util.UUID;

/** A request to notify a tenant. A null product name or SKU is unknown. */
public record LowStockNotification(UUID messageId, UUID tenantId, UUID alertId, UUID productId, String productName,
                                   String productSku, long quantity, int threshold, Instant detectedAt) {}
