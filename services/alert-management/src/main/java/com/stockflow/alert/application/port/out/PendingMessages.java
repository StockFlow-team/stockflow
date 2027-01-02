package com.stockflow.alert.application.port.out;

public interface PendingMessages {
    /** Outbox rows that the broker has not received yet, of all tenants. */
    long count();
}
