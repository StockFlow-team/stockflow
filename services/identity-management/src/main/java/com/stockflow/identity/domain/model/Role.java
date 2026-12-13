package com.stockflow.identity.domain.model;

public enum Role {
    OWNER("catalog.read catalog.write inventory.read inventory.write"),
    MANAGER("catalog.read inventory.read inventory.write"),
    VIEWER("catalog.read inventory.read");

    private final String scope;

    Role(String scope) {
        this.scope = scope;
    }

    public String scope() {
        return scope;
    }
}
