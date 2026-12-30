package com.stockflow.notification.application.port.out;

import com.stockflow.notification.domain.model.NotificationSettings;

import java.util.Optional;
import java.util.UUID;

public interface SettingsRepository {
    Optional<NotificationSettings> find(UUID tenant);
    void save(UUID tenant, NotificationSettings settings);
}
