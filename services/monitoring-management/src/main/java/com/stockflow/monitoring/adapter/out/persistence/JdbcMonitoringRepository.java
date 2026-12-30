package com.stockflow.monitoring.adapter.out.persistence;

import com.stockflow.monitoring.application.port.in.MonitoringUseCase.ProductView;
import com.stockflow.monitoring.application.port.out.MonitoringRepository;
import com.stockflow.monitoring.domain.model.ProductRule;
import com.stockflow.monitoring.domain.model.ProductStock;
import com.stockflow.monitoring.domain.model.Threshold;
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
public class JdbcMonitoringRepository implements MonitoringRepository {
    private static final RowMapper<Threshold> THRESHOLD =
            (row, index) -> new Threshold(row.getInt("low_stock_threshold"));

    private static final RowMapper<ProductStock> STOCK = (row, index) -> new ProductStock(
            row.getObject("product_id", UUID.class), row.getString("product_name"), row.getString("product_sku"),
            row.getLong("quantity"), row.getBoolean("low_stock"));

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public JdbcMonitoringRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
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
    public Optional<Threshold> settings(UUID tenant) {
        return jdbc.sql("SELECT low_stock_threshold FROM monitoring_settings WHERE tenant_id = :tenant")
                .param("tenant", tenant).query(THRESHOLD).optional();
    }

    @Override
    public void saveSettings(UUID tenant, Threshold threshold, Instant now) {
        jdbc.sql("""
                INSERT INTO monitoring_settings (tenant_id, low_stock_threshold, updated_at)
                VALUES (:tenant, :threshold, :now)
                ON CONFLICT (tenant_id) DO UPDATE
                SET low_stock_threshold = EXCLUDED.low_stock_threshold, updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("threshold", threshold.value()).param("now", timestamp(now)).update();
    }

    @Override
    public Optional<Threshold> rule(UUID tenant, UUID product) {
        return jdbc.sql("""
                SELECT low_stock_threshold FROM product_rules
                WHERE tenant_id = :tenant AND product_id = :product
                """)
                .param("tenant", tenant).param("product", product).query(THRESHOLD).optional();
    }

    @Override
    public List<ProductRule> rules(UUID tenant, int limit, int offset) {
        return jdbc.sql("""
                SELECT product_id, low_stock_threshold, updated_at FROM product_rules
                WHERE tenant_id = :tenant ORDER BY product_id LIMIT :limit OFFSET :offset
                """)
                .param("tenant", tenant).param("limit", limit).param("offset", offset)
                .query((row, index) -> new ProductRule(row.getObject("product_id", UUID.class),
                        new Threshold(row.getInt("low_stock_threshold")), updatedAt(row)))
                .list();
    }

    @Override
    public void saveRule(UUID tenant, ProductRule rule) {
        jdbc.sql("""
                INSERT INTO product_rules (tenant_id, product_id, low_stock_threshold, updated_at)
                VALUES (:tenant, :product, :threshold, :now)
                ON CONFLICT (tenant_id, product_id) DO UPDATE
                SET low_stock_threshold = EXCLUDED.low_stock_threshold, updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("product", rule.productId())
                .param("threshold", rule.threshold().value()).param("now", timestamp(rule.updatedAt())).update();
    }

    @Override
    public void deleteRule(UUID tenant, UUID product) {
        jdbc.sql("DELETE FROM product_rules WHERE tenant_id = :tenant AND product_id = :product")
                .param("tenant", tenant).param("product", product).update();
    }

    @Override
    public Optional<ProductStock> stock(UUID tenant, UUID product) {
        return jdbc.sql("""
                SELECT product_id, product_name, product_sku, quantity, low_stock FROM product_stock
                WHERE tenant_id = :tenant AND product_id = :product
                """)
                .param("tenant", tenant).param("product", product).query(STOCK).optional();
    }

    @Override
    public List<ProductStock> stockWithoutRule(UUID tenant) {
        return jdbc.sql("""
                SELECT product_id, product_name, product_sku, quantity, low_stock FROM product_stock s
                WHERE tenant_id = :tenant AND NOT EXISTS (
                    SELECT 1 FROM product_rules r
                    WHERE r.tenant_id = s.tenant_id AND r.product_id = s.product_id)
                ORDER BY product_id
                """)
                .param("tenant", tenant).query(STOCK).list();
    }

    @Override
    public void saveStock(UUID tenant, ProductStock stock, Instant now) {
        jdbc.sql("""
                INSERT INTO product_stock (tenant_id, product_id, product_name, product_sku, quantity, low_stock,
                                           updated_at)
                VALUES (:tenant, :product, :name, :sku, :quantity, :lowStock, :now)
                ON CONFLICT (tenant_id, product_id) DO UPDATE
                SET product_name = EXCLUDED.product_name, product_sku = EXCLUDED.product_sku,
                    quantity = EXCLUDED.quantity, low_stock = EXCLUDED.low_stock, updated_at = EXCLUDED.updated_at
                """)
                .param("tenant", tenant).param("product", stock.productId())
                .param("name", stock.name()).param("sku", stock.sku())
                .param("quantity", stock.quantity()).param("lowStock", stock.lowStock())
                .param("now", timestamp(now)).update();
    }

    @Override
    public List<ProductView> products(UUID tenant, Boolean lowStock, int limit, int offset) {
        var query = jdbc.sql("""
                SELECT s.product_id, s.quantity, s.low_stock, s.updated_at,
                       COALESCE(r.low_stock_threshold, d.low_stock_threshold, :default) AS low_stock_threshold
                FROM product_stock s
                LEFT JOIN product_rules r ON r.tenant_id = s.tenant_id AND r.product_id = s.product_id
                LEFT JOIN monitoring_settings d ON d.tenant_id = s.tenant_id
                WHERE s.tenant_id = :tenant%s
                ORDER BY s.product_id LIMIT :limit OFFSET :offset
                """.formatted(lowStock == null ? "" : " AND s.low_stock = :lowStock"))
                .param("tenant", tenant).param("default", Threshold.DEFAULT.value())
                .param("limit", limit).param("offset", offset);
        if (lowStock != null) query = query.param("lowStock", lowStock);
        return query.query((row, index) -> new ProductView(row.getObject("product_id", UUID.class),
                row.getLong("quantity"), new Threshold(row.getInt("low_stock_threshold")),
                row.getBoolean("low_stock"), updatedAt(row))).list();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant updatedAt(ResultSet row) throws SQLException {
        return row.getObject("updated_at", OffsetDateTime.class).toInstant();
    }
}
