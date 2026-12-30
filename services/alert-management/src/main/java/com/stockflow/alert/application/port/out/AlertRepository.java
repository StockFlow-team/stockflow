package com.stockflow.alert.application.port.out;

import com.stockflow.alert.application.port.in.AlertUseCase.Summary;
import com.stockflow.alert.domain.model.Alert;
import com.stockflow.alert.domain.model.AlertCondition;
import com.stockflow.alert.domain.model.AlertStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public interface AlertRepository {
    /** Runs the work in one transaction. Work of the same tenant never overlaps. */
    <T> T exclusively(UUID tenant, Supplier<T> work);

    /** Returns false when the event was already processed. */
    boolean markProcessed(UUID eventId, Instant now);

    /** The open or acknowledged alert, of which there is at most one. */
    Optional<Alert> active(UUID tenant, UUID product, AlertCondition condition);

    Optional<Alert> find(UUID tenant, UUID id);
    List<Alert> list(UUID tenant, AlertStatus status, UUID product, int limit, int offset);
    Summary summary(UUID tenant);

    void insert(Alert alert);
    void updateStatus(Alert alert);
}
