package com.stockflow.identity.domain.model;

import java.util.UUID;

public record TenantMembership(UUID id, UUID userId, UUID tenantId, Role role, Status status) {
}
