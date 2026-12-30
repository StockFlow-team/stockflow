package com.stockflow.monitoring.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ThresholdCrossing(UUID tenantId, UUID productId, String productName, String productSku,
                                ThresholdStatus status, long quantity, Threshold threshold,
                                UUID correlationId, Instant occurredAt) {}
