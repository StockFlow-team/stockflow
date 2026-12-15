package com.stockflow.identity.domain.model;

import java.util.UUID;

public record Identity(User user, TenantMembership membership) {
    public Identity {
        if (!user.id().equals(membership.userId())) {
            throw new IllegalArgumentException("Invalid membership");
        }
    }

    public static Identity register(Email email, String displayName) {
        User user = new User(UUID.randomUUID(), email, displayName.strip(), Status.ACTIVE);
        TenantMembership membership = new TenantMembership(
                UUID.randomUUID(), user.id(), UUID.randomUUID(), Role.OWNER, Status.ACTIVE
        );
        return new Identity(user, membership);
    }

    public boolean active() {
        return user.status() == Status.ACTIVE && membership.status() == Status.ACTIVE;
    }
}
