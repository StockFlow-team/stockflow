package com.stockflow.notification.application.port.out;

public interface PendingMessages {
    /** Deliveries that are still waiting for their email, of all tenants. */
    long count();
}
