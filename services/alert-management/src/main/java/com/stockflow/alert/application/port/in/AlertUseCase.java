package com.stockflow.alert.application.port.in;

import com.stockflow.alert.domain.model.Alert;
import com.stockflow.alert.domain.model.AlertCondition;
import com.stockflow.alert.domain.model.AlertStatus;
import com.stockflow.alert.domain.model.ThresholdStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AlertUseCase {
    void thresholdChanged(ThresholdChange change);

    /** Newest first. A null status or product does not filter. */
    List<Alert> alerts(UUID tenant, AlertStatus status, UUID product, int limit, int offset);
    Summary summary(UUID tenant);
    Alert alert(UUID tenant, UUID id);
    Alert acknowledge(UUID tenant, UUID id, String user);

    /** A null product name or SKU is unknown. */
    record ThresholdChange(UUID eventId, UUID tenantId, UUID correlationId, UUID productId, String productName,
                           String productSku, AlertCondition condition, ThresholdStatus status, long quantity,
                           int threshold, Instant occurredAt) {}

    record Summary(long open, long acknowledged, long resolved) {}
}
