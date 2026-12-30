package com.stockflow.notification.application.port.out;

import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.DeliveryStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

public interface DeliveryRepository {
    /** Does nothing when the delivery already exists. */
    void insertIfAbsent(Delivery delivery);

    /** Changes an existing delivery in one transaction. Changes of the same delivery never overlap. */
    Delivery update(UUID id, UnaryOperator<Delivery> change);

    Optional<Delivery> find(UUID tenant, UUID id);
    List<Delivery> list(UUID tenant, DeliveryStatus status, int limit, int offset);
}
