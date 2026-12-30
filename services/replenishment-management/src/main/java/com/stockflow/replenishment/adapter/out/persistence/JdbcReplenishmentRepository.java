package com.stockflow.replenishment.adapter.out.persistence;

import com.stockflow.replenishment.application.port.out.ReplenishmentRepository;
import com.stockflow.replenishment.domain.model.ProductStock;
import com.stockflow.replenishment.domain.model.ProductTarget;
import com.stockflow.replenishment.domain.model.Suggestion;
import com.stockflow.replenishment.domain.model.SuggestionStatus;
import com.stockflow.replenishment.domain.model.TargetStock;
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
public class JdbcReplenishmentRepository implements ReplenishmentRepository {
    private static final RowMapper<TargetStock> TARGET = (row, index) -> new TargetStock(row.getInt("target_stock"));

    private static final RowMapper<ProductStock> STOCK = (row, index) -> new ProductStock(
            row.getObject("product_id", UUID.class), row.getString("product_name"), row.getString("product_sku"),
            row.getLong("quantity"), row.getBoolean("low_stock"), row.getObject("threshold", Integer.class),
            row.getBoolean("suggested"));

    private static final String SELECT_SUGGESTION = """
            SELECT id, tenant_id, product_id, product_name, product_sku, status, quantity, threshold, target_stock,
                   suggested_units, created_at, updated_at, decided_at, decided_by, closed_at
            FROM suggestions s
            """;

    private static final RowMapper<Suggestion> SUGGESTION = (row, index) -> new Suggestion(
            row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class),
            row.getObject("product_id", UUID.class), row.getString("product_name"), row.getString("product_sku"),
            SuggestionStatus.valueOf(row.getString("status")), row.getLong("quantity"), row.getInt("threshold"),
            row.getInt("target_stock"), row.getInt("suggested_units"),
            instant(row, "created_at"), instant(row, "updated_at"),
            instant(row, "decided_at"), row.getString("decided_by"), instant(row, "closed_at"));

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public JdbcReplenishmentRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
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
    public Optional<TargetStock> settings(UUID tenant) {
        return jdbc.sql("SELECT target_stock FROM replenishment_settings WHERE tenant_id = :tenant")
                .param("tenant", tenant).query(TARGET).optional();
    }

    @Override
    public void saveSettings(UUID tenant, TargetStock target, Instant now) {
        jdbc.sql("""
                INSERT INTO replenishment_settings (tenant_id, target_stock, updated_at)
                VALUES (:tenant, :target, :now)
                ON CONFLICT (tenant_id) DO UPDATE
                SET target_stock = EXCLUDED.target_stock, updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("target", target.value()).param("now", timestamp(now)).update();
    }

    @Override
    public Optional<TargetStock> target(UUID tenant, UUID product) {
        return jdbc.sql("SELECT target_stock FROM product_targets WHERE tenant_id = :tenant AND product_id = :product")
                .param("tenant", tenant).param("product", product).query(TARGET).optional();
    }

    @Override
    public List<ProductTarget> targets(UUID tenant, int limit, int offset) {
        return jdbc.sql("""
                SELECT product_id, target_stock, updated_at FROM product_targets
                WHERE tenant_id = :tenant ORDER BY product_id LIMIT :limit OFFSET :offset
                """)
                .param("tenant", tenant).param("limit", limit).param("offset", offset)
                .query((row, index) -> new ProductTarget(row.getObject("product_id", UUID.class),
                        new TargetStock(row.getInt("target_stock")), instant(row, "updated_at")))
                .list();
    }

    @Override
    public void saveTarget(UUID tenant, ProductTarget target) {
        jdbc.sql("""
                INSERT INTO product_targets (tenant_id, product_id, target_stock, updated_at)
                VALUES (:tenant, :product, :target, :now)
                ON CONFLICT (tenant_id, product_id) DO UPDATE
                SET target_stock = EXCLUDED.target_stock, updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("product", target.productId())
                .param("target", target.target().value()).param("now", timestamp(target.updatedAt())).update();
    }

    @Override
    public void deleteTarget(UUID tenant, UUID product) {
        jdbc.sql("DELETE FROM product_targets WHERE tenant_id = :tenant AND product_id = :product")
                .param("tenant", tenant).param("product", product).update();
    }

    @Override
    public Optional<ProductStock> stock(UUID tenant, UUID product) {
        return jdbc.sql("""
                SELECT product_id, product_name, product_sku, quantity, low_stock, threshold, suggested
                FROM product_stock WHERE tenant_id = :tenant AND product_id = :product
                """)
                .param("tenant", tenant).param("product", product).query(STOCK).optional();
    }

    @Override
    public void saveStock(UUID tenant, ProductStock stock, Instant now) {
        jdbc.sql("""
                INSERT INTO product_stock (tenant_id, product_id, product_name, product_sku, quantity, low_stock,
                                           threshold, suggested, updated_at)
                VALUES (:tenant, :product, :name, :sku, :quantity, :lowStock, :threshold, :suggested, :now)
                ON CONFLICT (tenant_id, product_id) DO UPDATE
                SET product_name = EXCLUDED.product_name, product_sku = EXCLUDED.product_sku,
                    quantity = EXCLUDED.quantity, low_stock = EXCLUDED.low_stock, threshold = EXCLUDED.threshold,
                    suggested = EXCLUDED.suggested, updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("product", stock.productId())
                .param("name", stock.name()).param("sku", stock.sku())
                .param("quantity", stock.quantity()).param("lowStock", stock.lowStock())
                .param("threshold", stock.threshold()).param("suggested", stock.suggested())
                .param("now", timestamp(now)).update();
    }

    @Override
    public Optional<Suggestion> pending(UUID tenant, UUID product) {
        return jdbc.sql(SELECT_SUGGESTION
                        + "WHERE tenant_id = :tenant AND product_id = :product AND status = 'PENDING'")
                .param("tenant", tenant).param("product", product).query(SUGGESTION).optional();
    }

    @Override
    public List<Suggestion> pendingWithDefaultTarget(UUID tenant) {
        return jdbc.sql(SELECT_SUGGESTION + """
                WHERE tenant_id = :tenant AND status = 'PENDING' AND NOT EXISTS (
                    SELECT 1 FROM product_targets t
                    WHERE t.tenant_id = s.tenant_id AND t.product_id = s.product_id)
                ORDER BY product_id
                """)
                .param("tenant", tenant).query(SUGGESTION).list();
    }

    @Override
    public Optional<Suggestion> find(UUID tenant, UUID id) {
        return jdbc.sql(SELECT_SUGGESTION + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).query(SUGGESTION).optional();
    }

    @Override
    public List<Suggestion> list(UUID tenant, SuggestionStatus status, UUID product, int limit, int offset) {
        var query = jdbc.sql(SELECT_SUGGESTION + "WHERE tenant_id = :tenant"
                + (status == null ? "" : " AND status = :status")
                + (product == null ? "" : " AND product_id = :product")
                + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("tenant", tenant).param("limit", limit).param("offset", offset);
        if (status != null) query = query.param("status", status.name());
        if (product != null) query = query.param("product", product);
        return query.query(SUGGESTION).list();
    }

    @Override
    public void insert(Suggestion suggestion) {
        jdbc.sql("""
                INSERT INTO suggestions (id, tenant_id, product_id, product_name, product_sku, status, quantity,
                                         threshold, target_stock, suggested_units, created_at, updated_at)
                VALUES (:id, :tenant, :product, :name, :sku, :status, :quantity,
                        :threshold, :target, :units, :created, :updated)
                """)
                .param("id", suggestion.id()).param("tenant", suggestion.tenantId())
                .param("product", suggestion.productId())
                .param("name", suggestion.productName()).param("sku", suggestion.productSku())
                .param("status", suggestion.status().name()).param("quantity", suggestion.quantity())
                .param("threshold", suggestion.threshold()).param("target", suggestion.targetStock())
                .param("units", suggestion.suggestedUnits())
                .param("created", timestamp(suggestion.createdAt()))
                .param("updated", timestamp(suggestion.updatedAt())).update();
    }

    @Override
    public void update(Suggestion suggestion) {
        jdbc.sql("""
                UPDATE suggestions
                SET product_name = :name, product_sku = :sku, status = :status, quantity = :quantity,
                    threshold = :threshold, target_stock = :target, suggested_units = :units, updated_at = :updated,
                    decided_at = :decided, decided_by = :user, closed_at = :closed
                WHERE tenant_id = :tenant AND id = :id
                """)
                .param("name", suggestion.productName()).param("sku", suggestion.productSku())
                .param("status", suggestion.status().name()).param("quantity", suggestion.quantity())
                .param("threshold", suggestion.threshold()).param("target", suggestion.targetStock())
                .param("units", suggestion.suggestedUnits()).param("updated", timestamp(suggestion.updatedAt()))
                .param("decided", timestamp(suggestion.decidedAt())).param("user", suggestion.decidedBy())
                .param("closed", timestamp(suggestion.closedAt()))
                .param("tenant", suggestion.tenantId()).param("id", suggestion.id()).update();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
