package com.stockflow.identity.domain.model;

public enum Role {
    OWNER("catalog.read catalog.write inventory.read inventory.write expiration.read expiration.write monitoring.read monitoring.write alerts.read alerts.write notifications.read notifications.write replenishment.read replenishment.write"),
    MANAGER("catalog.read inventory.read inventory.write expiration.read expiration.write monitoring.read monitoring.write alerts.read alerts.write notifications.read notifications.write replenishment.read replenishment.write"),
    VIEWER("catalog.read inventory.read expiration.read monitoring.read alerts.read notifications.read replenishment.read");

    private final String scope;

    Role(String scope) {
        this.scope = scope;
    }

    public String scope() {
        return scope;
    }
}
