package com.stockflow.alert.application.service;

import com.stockflow.alert.application.port.in.AlertUseCase;
import com.stockflow.alert.application.port.out.AlertRepository;
import com.stockflow.alert.application.port.out.NotificationRequests;
import com.stockflow.alert.domain.exception.AlertNotFoundException;
import com.stockflow.alert.domain.model.Alert;
import com.stockflow.alert.domain.model.AlertStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

public class AlertService implements AlertUseCase {
    private final AlertRepository repository;
    private final NotificationRequests notifications;
    private final Clock clock;

    public AlertService(AlertRepository repository, NotificationRequests notifications, Clock clock) {
        this.repository = repository;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Override
    public void thresholdChanged(ThresholdChange change) {
        repository.exclusively(change.tenantId(), () -> {
            Instant now = now();
            if (!repository.markProcessed(change.eventId(), now)) return null;

            var active = repository.active(change.tenantId(), change.productId(), change.condition());
            switch (change.status()) {
                case REACHED -> {
                    if (active.isEmpty()) open(change, now);
                }
                case CLEARED -> active.ifPresent(alert ->
                        repository.updateStatus(alert.resolve(toMicros(change.occurredAt()), now)));
            }
            return null;
        });
    }

    @Override
    public List<Alert> alerts(UUID tenant, AlertStatus status, UUID product, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || offset > 10000) {
            throw new IllegalArgumentException("Invalid pagination");
        }
        return repository.list(tenant, status, product, limit, offset);
    }

    @Override
    public Summary summary(UUID tenant) {
        return repository.summary(tenant);
    }

    @Override
    public Alert alert(UUID tenant, UUID id) {
        return repository.find(tenant, id).orElseThrow(AlertNotFoundException::new);
    }

    @Override
    public Alert acknowledge(UUID tenant, UUID id, String user) {
        return repository.exclusively(tenant, () -> {
            var alert = alert(tenant, id);
            var acknowledged = alert.acknowledge(user, now());
            if (acknowledged != alert) repository.updateStatus(acknowledged);
            return acknowledged;
        });
    }

    private void open(ThresholdChange change, Instant now) {
        var alert = Alert.open(change.tenantId(), change.productId(), change.condition(),
                change.quantity(), change.threshold(), toMicros(change.occurredAt()), now);
        repository.insert(alert);
        notifications.append(alert, change.productName(), change.productSku(), change.correlationId(), now);
    }

    private Instant now() {
        return toMicros(clock.instant());
    }

    // PostgreSQL stores microseconds.
    private static Instant toMicros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
