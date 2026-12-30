package com.stockflow.notification.application.port.in;

import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.DeliveryStatus;
import com.stockflow.notification.domain.model.LowStockNotification;
import com.stockflow.notification.domain.model.NotificationSettings;

import java.util.List;
import java.util.UUID;

public interface NotificationUseCase {
    NotificationSettings settings(UUID tenant);
    NotificationSettings configure(UUID tenant, String recipientEmail, boolean enabled);

    /** Newest first. A null status does not filter. */
    List<Delivery> deliveries(UUID tenant, DeliveryStatus status, int limit, int offset);
    Delivery delivery(UUID tenant, UUID id);

    /** Registers a received request. A failed one gets a new round of attempts, and a finished one stays as it is. */
    Delivery receive(LowStockNotification request);

    /** Makes the next attempt if it is due. The caller repeats this while the delivery is pending. */
    Delivery attempt(LowStockNotification request);
}
