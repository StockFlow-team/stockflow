package com.stockflow.alert.application.port.out;

import com.stockflow.alert.domain.model.Alert;

import java.time.Instant;
import java.util.UUID;

public interface NotificationRequests {
    /**
     * Records the request in the current transaction, to be sent after it commits.
     * A null product name or SKU is unknown.
     */
    void append(Alert alert, String productName, String productSku, UUID correlationId, Instant now);
}
