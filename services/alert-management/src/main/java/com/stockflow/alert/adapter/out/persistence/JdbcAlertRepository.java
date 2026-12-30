package com.stockflow.alert.adapter.out.persistence;

import com.stockflow.alert.application.port.in.AlertUseCase.Summary;
import com.stockflow.alert.application.port.out.AlertRepository;
import com.stockflow.alert.domain.model.Alert;
import com.stockflow.alert.domain.model.AlertCondition;
import com.stockflow.alert.domain.model.AlertStatus;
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
import java.util.function.Supplier;

@Repository
public class JdbcAlertRepository implements AlertRepository {
    private static final String SELECT = """
            SELECT id, tenant_id, product_id, condition, status, quantity, threshold, opened_at,
                   acknowledged_at, acknowledged_by, resolved_at, updated_at
            FROM alerts
            """;

    private static final RowMapper<Alert> ALERT = (row, index) -> new Alert(
            row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class),
            row.getObject("product_id", UUID.class), AlertCondition.valueOf(row.getString("condition")),
            AlertStatus.valueOf(row.getString("status")), row.getLong("quantity"), row.getInt("threshold"),
            instant(row, "opened_at"), instant(row, "acknowledged_at"), row.getString("acknowledged_by"),
            instant(row, "resolved_at"), instant(row, "updated_at"));

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public JdbcAlertRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T exclusively(UUID tenant, Supplier<T> work) {
        return transaction.execute(status -> {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:tenant, 0))")
                    .param("tenant", tenant.toString())
                    .query((row, index) -> Boolean.TRUE).single();
            return work.get();
        });
    }

    @Override
    public boolean markProcessed(UUID eventId, Instant now) {
        return jdbc.sql("""
                INSERT INTO processed_events (event_id, processed_at) VALUES (:event, :now)
                ON CONFLICT (event_id) DO NOTHING
                """)
                .param("event", eventId).param("now", timestamp(now)).update() == 1;
    }

    @Override
    public Optional<Alert> active(UUID tenant, UUID product, AlertCondition condition) {
        return jdbc.sql(SELECT + """
                WHERE tenant_id = :tenant AND product_id = :product AND condition = :condition
                  AND status <> 'RESOLVED'
                """)
                .param("tenant", tenant).param("product", product).param("condition", condition.name())
                .query(ALERT).optional();
    }

    @Override
    public Optional<Alert> find(UUID tenant, UUID id) {
        return jdbc.sql(SELECT + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).query(ALERT).optional();
    }

    @Override
    public List<Alert> list(UUID tenant, AlertStatus status, UUID product, int limit, int offset) {
        var query = jdbc.sql(SELECT + "WHERE tenant_id = :tenant"
                + (status == null ? "" : " AND status = :status")
                + (product == null ? "" : " AND product_id = :product")
                + " ORDER BY opened_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("tenant", tenant).param("limit", limit).param("offset", offset);
        if (status != null) query = query.param("status", status.name());
        if (product != null) query = query.param("product", product);
        return query.query(ALERT).list();
    }

    @Override
    public Summary summary(UUID tenant) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'OPEN') AS open,
                       count(*) FILTER (WHERE status = 'ACKNOWLEDGED') AS acknowledged,
                       count(*) FILTER (WHERE status = 'RESOLVED') AS resolved
                FROM alerts WHERE tenant_id = :tenant
                """)
                .param("tenant", tenant)
                .query((row, index) -> new Summary(
                        row.getLong("open"), row.getLong("acknowledged"), row.getLong("resolved")))
                .single();
    }

    @Override
    public void insert(Alert alert) {
        jdbc.sql("""
                INSERT INTO alerts (id, tenant_id, product_id, condition, status, quantity, threshold,
                                    opened_at, updated_at)
                VALUES (:id, :tenant, :product, :condition, :status, :quantity, :threshold, :opened, :updated)
                """)
                .param("id", alert.id()).param("tenant", alert.tenantId()).param("product", alert.productId())
                .param("condition", alert.condition().name()).param("status", alert.status().name())
                .param("quantity", alert.quantity()).param("threshold", alert.threshold())
                .param("opened", timestamp(alert.openedAt())).param("updated", timestamp(alert.updatedAt()))
                .update();
    }

    @Override
    public void updateStatus(Alert alert) {
        jdbc.sql("""
                UPDATE alerts
                SET status = :status, acknowledged_at = :acknowledged, acknowledged_by = :user,
                    resolved_at = :resolved, updated_at = :updated
                WHERE tenant_id = :tenant AND id = :id
                """)
                .param("status", alert.status().name())
                .param("acknowledged", timestamp(alert.acknowledgedAt())).param("user", alert.acknowledgedBy())
                .param("resolved", timestamp(alert.resolvedAt())).param("updated", timestamp(alert.updatedAt()))
                .param("tenant", alert.tenantId()).param("id", alert.id()).update();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
