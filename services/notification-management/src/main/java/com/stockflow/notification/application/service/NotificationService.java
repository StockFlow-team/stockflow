package com.stockflow.notification.application.service;

import com.stockflow.notification.application.port.in.NotificationUseCase;
import com.stockflow.notification.application.port.out.DeliveryRepository;
import com.stockflow.notification.application.port.out.EmailSender;
import com.stockflow.notification.application.port.out.EmailSender.EmailNotSentException;
import com.stockflow.notification.application.port.out.SettingsRepository;
import com.stockflow.notification.domain.exception.DeliveryNotFoundException;
import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.DeliveryStatus;
import com.stockflow.notification.domain.model.Email;
import com.stockflow.notification.domain.model.LowStockNotification;
import com.stockflow.notification.domain.model.NotificationSettings;
import com.stockflow.notification.domain.model.RetryPolicy;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class NotificationService implements NotificationUseCase {
    private final SettingsRepository settings;
    private final DeliveryRepository deliveries;
    private final EmailSender emails;
    private final RetryPolicy retries;
    private final Clock clock;

    // Emails already accepted whose result the database could not store. They must not be sent again.
    private final Map<UUID, Accepted> unrecorded = new ConcurrentHashMap<>();

    public NotificationService(SettingsRepository settings, DeliveryRepository deliveries, EmailSender emails,
                               RetryPolicy retries, Clock clock) {
        this.settings = settings;
        this.deliveries = deliveries;
        this.emails = emails;
        this.retries = retries;
        this.clock = clock;
    }

    @Override
    public NotificationSettings settings(UUID tenant) {
        return settings.find(tenant).orElse(NotificationSettings.NONE);
    }

    @Override
    public NotificationSettings configure(UUID tenant, String recipientEmail, boolean enabled) {
        var updated = new NotificationSettings(recipientEmail, enabled, now());
        settings.save(tenant, updated);
        return updated;
    }

    @Override
    public List<Delivery> deliveries(UUID tenant, DeliveryStatus status, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || offset > 10000) {
            throw new IllegalArgumentException("Invalid pagination");
        }
        return deliveries.list(tenant, status, limit, offset);
    }

    @Override
    public Delivery delivery(UUID tenant, UUID id) {
        return deliveries.find(tenant, id).orElseThrow(DeliveryNotFoundException::new);
    }

    @Override
    public Delivery receive(LowStockNotification request) {
        deliveries.insertIfAbsent(Delivery.open(request, now()));
        return deliveries.update(request.messageId(), delivery ->
                delivery.status() == DeliveryStatus.FAILED ? delivery.restart(now()) : delivery);
    }

    // The delivery stays locked while its email is sent. Another copy of the
    // message waits for this result, so it cannot send a second email.
    @Override
    public Delivery attempt(LowStockNotification request) {
        var result = deliveries.update(request.messageId(), delivery ->
                delivery.isDue(now()) ? send(request, delivery) : delivery);
        unrecorded.remove(request.messageId());
        return result;
    }

    private Delivery send(LowStockNotification request, Delivery delivery) {
        var accepted = unrecorded.get(delivery.id());
        if (accepted == null) {
            var recipient = settings(delivery.tenantId()).activeRecipient();
            if (recipient.isEmpty()) return delivery.skipped(now());
            try {
                emails.send(Email.lowStock(request, recipient.get()));
            } catch (EmailNotSentException exception) {
                return delivery.attemptFailed(recipient.get(), exception.getMessage(), retries, now());
            }
            accepted = new Accepted(recipient.get(), now());
            unrecorded.put(delivery.id(), accepted);
        }
        return delivery.sent(accepted.recipient(), accepted.at(), now());
    }

    // PostgreSQL stores microseconds.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private record Accepted(String recipient, Instant at) {}
}
