package com.stockflow.monitoring.adapter.out.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.stockflow.monitoring.domain.model.ThresholdCrossing;

import java.util.UUID;

/** Message defined by contracts/events/monitoring/threshold-reached.v1.schema.json. */
record ThresholdReachedEvent(UUID eventId, String eventType, int schemaVersion, String occurredAt, String source,
                             UUID tenantId, UUID correlationId, Payload payload) {
    static final String TOPIC = "monitoring.threshold-reached.v1";

    // An unknown name or SKU is left out: the contract does not allow null.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Payload(UUID productId, String productName, String productSku, String condition, String status,
                   long quantity, int threshold) {}

    static ThresholdReachedEvent from(ThresholdCrossing crossing) {
        return new ThresholdReachedEvent(UUID.randomUUID(), "monitoring.threshold-reached", 1,
                crossing.occurredAt().toString(), "monitoring-management",
                crossing.tenantId(), crossing.correlationId(),
                new Payload(crossing.productId(), crossing.productName(), crossing.productSku(),
                        "LOW_STOCK", crossing.status().name(), crossing.quantity(), crossing.threshold().value()));
    }

    // One key per product keeps its events in a single, ordered partition.
    String key() {
        return tenantId + ":" + payload.productId();
    }
}
