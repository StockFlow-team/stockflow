package com.stockflow.notification.adapter.out.persistence;

import com.stockflow.notification.application.port.out.DeliveryRepository;
import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.DeliveryStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

@Repository
public class JdbcDeliveryRepository implements DeliveryRepository {
    private static final String SELECT = """
            SELECT id, tenant_id, alert_id, product_id, product_name, product_sku, quantity, threshold,
                   recipient_email, status, attempts, next_attempt_at, last_error, created_at, updated_at, sent_at
            FROM deliveries
            """;

    private static final RowMapper<Delivery> DELIVERY = (row, index) -> new Delivery(
            row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class),
            row.getObject("alert_id", UUID.class), row.getObject("product_id", UUID.class),
            row.getString("product_name"), row.getString("product_sku"),
            row.getLong("quantity"), row.getInt("threshold"), row.getString("recipient_email"),
            DeliveryStatus.valueOf(row.getString("status")), row.getInt("attempts"),
            instant(row, "next_attempt_at"), row.getString("last_error"),
            instant(row, "created_at"), instant(row, "updated_at"), instant(row, "sent_at"));

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public JdbcDeliveryRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void insertIfAbsent(Delivery delivery) {
        jdbc.sql("""
                INSERT INTO deliveries (id, tenant_id, alert_id, product_id, product_name, product_sku, quantity,
                                        threshold, status, attempts, next_attempt_at, created_at, updated_at)
                VALUES (:id, :tenant, :alert, :product, :name, :sku, :quantity,
                        :threshold, :status, :attempts, :next, :created, :updated)
                ON CONFLICT (id) DO NOTHING
                """)
                .param("id", delivery.id()).param("tenant", delivery.tenantId())
                .param("alert", delivery.alertId()).param("product", delivery.productId())
                .param("name", delivery.productName()).param("sku", delivery.productSku())
                .param("quantity", delivery.quantity()).param("threshold", delivery.threshold())
                .param("status", delivery.status().name()).param("attempts", delivery.attempts())
                .param("next", timestamp(delivery.nextAttemptAt()))
                .param("created", timestamp(delivery.createdAt()))
                .param("updated", timestamp(delivery.updatedAt())).update();
    }

    @Override
    public Delivery update(UUID id, UnaryOperator<Delivery> change) {
        return transaction.execute(status -> {
            var current = jdbc.sql(SELECT + "WHERE id = :id FOR UPDATE").param("id", id).query(DELIVERY).single();
            var updated = change.apply(current);
            if (updated != current) save(updated);
            return updated;
        });
    }

    @Override
    public Optional<Delivery> find(UUID tenant, UUID id) {
        return jdbc.sql(SELECT + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).query(DELIVERY).optional();
    }

    @Override
    public List<Delivery> list(UUID tenant, DeliveryStatus status, int limit, int offset) {
        var query = jdbc.sql(SELECT + "WHERE tenant_id = :tenant"
                + (status == null ? "" : " AND status = :status")
                + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("tenant", tenant).param("limit", limit).param("offset", offset);
        if (status != null) query = query.param("status", status.name());
        return query.query(DELIVERY).list();
    }

    private void save(Delivery delivery) {
        jdbc.sql("""
                UPDATE deliveries
                SET recipient_email = :recipient, status = :status, attempts = :attempts, next_attempt_at = :next,
                    last_error = :error, updated_at = :updated, sent_at = :sent
                WHERE id = :id
                """)
                .param("recipient", delivery.recipientEmail()).param("status", delivery.status().name())
                .param("attempts", delivery.attempts()).param("next", timestamp(delivery.nextAttemptAt()))
                .param("error", delivery.lastError()).param("updated", timestamp(delivery.updatedAt()))
                .param("sent", timestamp(delivery.sentAt())).param("id", delivery.id()).update();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
