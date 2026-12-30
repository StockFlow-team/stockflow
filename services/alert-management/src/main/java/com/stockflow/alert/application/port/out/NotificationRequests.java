package com.stockflow.alert.application.port.out;

import com.stockflow.alert.domain.model.Alert;

import java.time.Instant;
import java.util.UUID;

public interface NotificationRequests {
    /** Records the request in the current transaction, to be sent after it commits. */
    void append(Alert alert, UUID correlationId, Instant now);
}
