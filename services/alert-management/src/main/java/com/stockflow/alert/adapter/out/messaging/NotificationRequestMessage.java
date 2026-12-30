package com.stockflow.alert.adapter.out.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.stockflow.alert.domain.model.Alert;

import java.util.UUID;

/** Message defined by contracts/messages/notifications/send.v1.schema.json. */
record NotificationRequestMessage(UUID messageId, String messageType, int schemaVersion, String occurredAt,
                                  String source, UUID tenantId, UUID correlationId, Payload payload) {

    // An unknown name or SKU is left out: the contract does not allow null.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Payload(UUID alertId, String condition, UUID productId, String productName, String productSku,
                   long quantity, int threshold) {}

    static NotificationRequestMessage from(Alert alert, String productName, String productSku, UUID correlationId) {
        return new NotificationRequestMessage(UUID.randomUUID(), "notifications.send", 1,
                alert.openedAt().toString(), "alert-management", alert.tenantId(), correlationId,
                new Payload(alert.id(), alert.condition().name(), alert.productId(),
                        productName, productSku, alert.quantity(), alert.threshold()));
    }
}
