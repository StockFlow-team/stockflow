package com.stockflow.monitoring.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ProductRule(UUID productId, Threshold threshold, Instant updatedAt) {}
