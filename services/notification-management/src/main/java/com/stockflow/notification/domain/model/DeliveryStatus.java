package com.stockflow.notification.domain.model;

public enum DeliveryStatus {
    /** Attempts are in progress. */
    PENDING,
    SENT,
    /** The attempts are exhausted. */
    FAILED,
    /** The tenant had no recipient or had notifications disabled. */
    SKIPPED
}
