package com.stockflow.identity.domain.model;

public enum Role {
    OWNER("catalog.read catalog.write inventory.read inventory.write expiration.read expiration.write"),
    MANAGER("catalog.read inventory.read inventory.write expiration.read expiration.write"),
    VIEWER("catalog.read inventory.read expiration.read");

    private final String scope;

    Role(String scope) {
        this.scope = scope;
    }

    public String scope() {
        return scope;
    }
}
