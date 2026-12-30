package com.stockflow.alert.adapter.out.messaging;

import com.stockflow.alert.domain.model.Alert;

import java.util.UUID;

/** Message defined by contracts/messages/notifications/send.v1.schema.json. */
record NotificationRequestMessage(UUID messageId, String messageType, int schemaVersion, String occurredAt,
                                  String source, UUID tenantId, UUID correlationId, Payload payload) {

    record Payload(UUID alertId, String condition, UUID productId, long quantity, int threshold) {}

    static NotificationRequestMessage from(Alert alert, UUID correlationId) {
        return new NotificationRequestMessage(UUID.randomUUID(), "notifications.send", 1,
                alert.openedAt().toString(), "alert-management", alert.tenantId(), correlationId,
                new Payload(alert.id(), alert.condition().name(), alert.productId(),
                        alert.quantity(), alert.threshold()));
    }
}
