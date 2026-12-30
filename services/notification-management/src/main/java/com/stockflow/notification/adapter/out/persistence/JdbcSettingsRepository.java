package com.stockflow.notification.adapter.out.persistence;

import com.stockflow.notification.application.port.out.SettingsRepository;
import com.stockflow.notification.domain.model.NotificationSettings;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcSettingsRepository implements SettingsRepository {
    private final JdbcClient jdbc;

    public JdbcSettingsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<NotificationSettings> find(UUID tenant) {
        return jdbc.sql("""
                SELECT recipient_email, enabled, updated_at FROM notification_settings
                WHERE tenant_id = :tenant
                """)
                .param("tenant", tenant)
                .query((row, index) -> new NotificationSettings(row.getString("recipient_email"),
                        row.getBoolean("enabled"), row.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    @Override
    public void save(UUID tenant, NotificationSettings settings) {
        jdbc.sql("""
                INSERT INTO notification_settings (tenant_id, recipient_email, enabled, updated_at)
                VALUES (:tenant, :recipient, :enabled, :now)
                ON CONFLICT (tenant_id) DO UPDATE
                SET recipient_email = EXCLUDED.recipient_email, enabled = EXCLUDED.enabled,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("recipient", settings.recipientEmail())
                .param("enabled", settings.enabled())
                .param("now", settings.updatedAt().atOffset(ZoneOffset.UTC)).update();
    }
}
