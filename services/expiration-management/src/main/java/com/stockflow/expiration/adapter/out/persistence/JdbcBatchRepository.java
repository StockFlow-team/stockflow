package com.stockflow.expiration.adapter.out.persistence;

import com.stockflow.expiration.application.port.out.BatchRepository;
import com.stockflow.expiration.domain.exception.ExpirationException;
import com.stockflow.expiration.domain.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;

@Repository
public class JdbcBatchRepository implements BatchRepository {
    private static final RowMapper<ProductBatch> BATCH = (row, index) -> {
        var closedAt = row.getObject("closed_at", OffsetDateTime.class);
        return new ProductBatch(row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class),
                row.getObject("product_id", UUID.class),
                new BatchDetails(new BatchCode(row.getString("batch_code")),
                        row.getObject("manufactured_on", LocalDate.class), row.getObject("expires_on", LocalDate.class)),
                closedAt == null ? null : closedAt.toInstant(),
                row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant());
    };

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcBatchRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static MapSqlParameterSource key(UUID tenant, UUID id) {
        return new MapSqlParameterSource("tenant", tenant).addValue("id", id);
    }

    private static MapSqlParameterSource values(UUID tenant, UUID id, BatchDetails details) {
        return key(tenant, id).addValue("code", details.code().value())
                .addValue("manufactured", details.manufacturedOn(), Types.DATE)
                .addValue("expires", details.expiresOn(), Types.DATE);
    }

    @Override
    public ProductBatch insert(UUID tenant, UUID product, BatchDetails details) {
        return write("""
                INSERT INTO product_batches (id, tenant_id, product_id, batch_code, manufactured_on, expires_on)
                VALUES (:id, :tenant, :product, :code, :manufactured, :expires)
                RETURNING *
                """, values(tenant, UUID.randomUUID(), details).addValue("product", product)).orElseThrow();
    }

    @Override
    public Optional<ProductBatch> find(UUID tenant, UUID id) {
        return jdbc.query("SELECT * FROM product_batches WHERE tenant_id = :tenant AND id = :id",
                key(tenant, id), BATCH).stream().findFirst();
    }

    @Override
    public Optional<ProductBatch> updateOpen(UUID tenant, UUID id, BatchDetails details) {
        return write("""
                UPDATE product_batches SET batch_code = :code, manufactured_on = :manufactured,
                    expires_on = :expires, updated_at = CURRENT_TIMESTAMP
                WHERE tenant_id = :tenant AND id = :id AND closed_at IS NULL
                RETURNING *
                """, values(tenant, id, details));
    }

    @Override
    public Optional<ProductBatch> closeOpen(UUID tenant, UUID id) {
        return write("""
                UPDATE product_batches SET closed_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                WHERE tenant_id = :tenant AND id = :id AND closed_at IS NULL
                RETURNING *
                """, key(tenant, id));
    }

    private Optional<ProductBatch> write(String sql, MapSqlParameterSource params) {
        try {
            return jdbc.query(sql, params, BATCH).stream().findFirst();
        } catch (DuplicateKeyException duplicate) {
            throw new ExpirationException(ExpirationException.Code.DUPLICATE_BATCH,
                    "Batch code already exists for this product");
        }
    }

    @Override
    public List<ProductBatch> list(UUID tenant, UUID product, ExpirationStatus status,
                                   ExpirationWindow window, int limit, int offset) {
        var params = new MapSqlParameterSource("tenant", tenant).addValue("limit", limit).addValue("offset", offset);
        String sql = "SELECT * FROM product_batches WHERE tenant_id = :tenant";
        if (product != null) {
            sql += " AND product_id = :product";
            params.addValue("product", product);
        }
        if (status != null) {
            sql += " AND " + condition(status, window, params);
        }
        return jdbc.query(sql + " ORDER BY expires_on, id LIMIT :limit OFFSET :offset", params, BATCH);
    }

    @Override
    public Map<ExpirationStatus, Long> counts(UUID tenant, ExpirationWindow window) {
        var params = new MapSqlParameterSource("tenant", tenant);
        var columns = new StringJoiner(", ");
        for (var status : ExpirationStatus.values()) {
            columns.add("COUNT(*) FILTER (WHERE " + condition(status, window, params) + ") AS " + status.name());
        }
        return jdbc.queryForObject("SELECT " + columns + " FROM product_batches WHERE tenant_id = :tenant",
                params, (row, index) -> {
                    var totals = new EnumMap<ExpirationStatus, Long>(ExpirationStatus.class);
                    for (var status : ExpirationStatus.values()) {
                        totals.put(status, row.getLong(status.name()));
                    }
                    return totals;
                });
    }

    private static String condition(ExpirationStatus status, ExpirationWindow window, MapSqlParameterSource params) {
        if (status == ExpirationStatus.CLOSED) return "closed_at IS NOT NULL";
        var dates = window.dates(status);
        String filter = "closed_at IS NULL";
        if (dates.from() != null) {
            filter += " AND expires_on >= :from" + status.name();
            params.addValue("from" + status.name(), dates.from());
        }
        if (dates.through() != null) {
            filter += " AND expires_on <= :through" + status.name();
            params.addValue("through" + status.name(), dates.through());
        }
        return filter;
    }

    @Override
    public ExpirationSettings settings(UUID tenant) {
        return jdbc.query("SELECT warning_days FROM expiration_settings WHERE tenant_id = :tenant",
                Map.of("tenant", tenant), (row, index) -> new ExpirationSettings(row.getInt(1)))
                .stream().findFirst().orElse(ExpirationSettings.DEFAULT);
    }

    @Override
    public void configure(UUID tenant, ExpirationSettings settings) {
        jdbc.update("""
                INSERT INTO expiration_settings (tenant_id, warning_days) VALUES (:tenant, :days)
                ON CONFLICT (tenant_id) DO UPDATE SET warning_days = EXCLUDED.warning_days, updated_at = CURRENT_TIMESTAMP
                """, Map.of("tenant", tenant, "days", settings.warningDays()));
    }
}
