package com.stockflow.replenishment.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ProductTarget(UUID productId, TargetStock target, Instant updatedAt) {}
