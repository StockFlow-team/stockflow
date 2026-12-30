
package com.stockflow.inventory.adapter.out.persistence;

import com.stockflow.inventory.adapter.out.messaging.OutboxEventWriter;
import com.stockflow.inventory.application.port.out.InventoryRepository;
import com.stockflow.inventory.domain.model.*;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcInventoryRepository
        implements InventoryRepository {

    private final JdbcClient jdbc;
    private final OutboxEventWriter outbox;

    public JdbcInventoryRepository(
            JdbcClient jdbc,
            OutboxEventWriter outbox
    ) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    private static final RowMapper<InventoryItem> ITEM_MAPPER =
            (rs, rowNum) -> new InventoryItem(
                    rs.getObject("tenant_id", UUID.class),
                    rs.getObject("product_id", UUID.class),
                    rs.getLong("quantity"),
                    rs.getObject(
                            "updated_at",
                            OffsetDateTime.class
                    ).toInstant()
            );

    private static final RowMapper<StockMovement> MOVEMENT_MAPPER =
            (rs, rowNum) -> new StockMovement(
                    rs.getObject("movement_id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getObject("product_id", UUID.class),
                    MovementType.valueOf(rs.getString("type")),
                    rs.getLong("quantity"),
                    rs.getLong("quantity_after"),
                    rs.getObject(
                            "created_at",
                            OffsetDateTime.class
                    ).toInstant()
            );

    @Override
    public Optional<StockMovement> findMovement(
            UUID tenantId,
            UUID movementId
    ) {

        return jdbc.sql("""
                SELECT *
                FROM stock_movements
                WHERE tenant_id = :tenantId
                  AND movement_id = :movementId
                """)
                .param("tenantId", tenantId)
                .param("movementId", movementId)
                .query(MOVEMENT_MAPPER)
                .optional();
    }

    @Override
    @Transactional(
            isolation = Isolation.READ_COMMITTED,
            timeout = 10
    )
    public MovementResult applyMovement(
            UUID tenantId,
            MovementCommand command,
            CatalogProduct product,
            Instant now
    ) {

        // Serialize requests sharing the same idempotency key.
        String lockKey = tenantId + ":" + command.movementId();

        jdbc.sql("""
                SELECT pg_advisory_xact_lock(
                    hashtextextended(:lockKey, 0)
                )
                """)
                .param("lockKey", lockKey)
                .query((rs, rowNum) -> Boolean.TRUE)
                .single();

        // Recheck after acquiring the transaction-level lock.
        var existing = findMovement(
                tenantId,
                command.movementId()
        );

        if (existing.isPresent()) {
            return MovementResult.replay(
                    existing.get(),
                    command
            );
        }

        // Initialize a stock record when necessary.
        jdbc.sql("""
                INSERT INTO inventory_items (
                    tenant_id,
                    product_id,
                    quantity,
                    updated_at
                )
                VALUES (
                    :tenantId,
                    :productId,
                    0,
                    :updatedAt
                )
                ON CONFLICT (tenant_id, product_id)
                DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("productId", command.productId())
                .param(
                        "updatedAt",
                        now.atOffset(ZoneOffset.UTC)
                )
                .update();

        // Lock the current inventory row until commit or rollback.
        InventoryItem current = jdbc.sql("""
                SELECT *
                FROM inventory_items
                WHERE tenant_id = :tenantId
                  AND product_id = :productId
                FOR UPDATE
                """)
                .param("tenantId", tenantId)
                .param("productId", command.productId())
                .query(ITEM_MAPPER)
                .single();

        // Apply domain invariants.
        Instant effectiveTime = now.isBefore(current.updatedAt())
                ? current.updatedAt()
                : now;

        InventoryItem updated = current.apply(
                command,
                effectiveTime
        );

        // Persist the new inventory state.
        int updatedRows = jdbc.sql("""
                UPDATE inventory_items
                SET quantity = :quantity,
                    updated_at = :updatedAt
                WHERE tenant_id = :tenantId
                  AND product_id = :productId
                """)
                .param("quantity", updated.quantity())
                .param(
                        "updatedAt",
                        updated.updatedAt().atOffset(ZoneOffset.UTC)
                )
                .param("tenantId", tenantId)
                .param("productId", command.productId())
                .update();

        if (updatedRows != 1) {
            throw new IllegalStateException(
                    "Inventory update did not affect exactly one row"
            );
        }

        // Record the immutable stock movement.
        StockMovement movement = new StockMovement(
                command.movementId(),
                tenantId,
                command.productId(),
                command.type(),
                command.quantity(),
                updated.quantity(),
                effectiveTime
        );

        jdbc.sql("""
                INSERT INTO stock_movements (
                    tenant_id,
                    movement_id,
                    product_id,
                    type,
                    quantity,
                    quantity_after,
                    created_at
                )
                VALUES (
                    :tenantId,
                    :movementId,
                    :productId,
                    :type,
                    :quantity,
                    :quantityAfter,
                    :createdAt
                )
                """)
                .param("tenantId", movement.tenantId())
                .param("movementId", movement.movementId())
                .param("productId", movement.productId())
                .param("type", movement.type().name())
                .param("quantity", movement.quantity())
                .param("quantityAfter", movement.quantityAfter())
                .param(
                        "createdAt",
                        movement.createdAt().atOffset(ZoneOffset.UTC)
                )
                .update();

        // Announce the movement in the same transaction.
        outbox.append(movement, product);

        return MovementResult.created(movement);
    }

    @Override
    public Optional<InventoryItem> findItem(
            UUID tenantId,
            UUID productId
    ) {

        return jdbc.sql("""
                SELECT *
                FROM inventory_items
                WHERE tenant_id = :tenantId
                  AND product_id = :productId
                """)
                .param("tenantId", tenantId)
                .param("productId", productId)
                .query(ITEM_MAPPER)
                .optional();
    }

    @Override
    public List<InventoryItem> findAll(
            UUID tenantId,
            long maxQuantity,
            int limit,
            int offset
    ) {

        return jdbc.sql("""
                SELECT *
                FROM inventory_items
                WHERE tenant_id = :tenantId
                  AND quantity <= :maxQuantity
                ORDER BY quantity ASC, product_id ASC
                LIMIT :limit
                OFFSET :offset
                """)
                .param("tenantId", tenantId)
                .param("maxQuantity", maxQuantity)
                .param("limit", limit)
                .param("offset", offset)
                .query(ITEM_MAPPER)
                .list();
    }

    @Override
    public List<StockMovement> findHistory(
            UUID tenantId,
            UUID productId,
            int limit,
            int offset
    ) {

        String sql = """
                SELECT *
                FROM stock_movements
                WHERE tenant_id = :tenantId
                """;

        if (productId != null) {
            sql += " AND product_id = :productId ";
        }

        sql += """
                ORDER BY created_at DESC, movement_id DESC
                LIMIT :limit
                OFFSET :offset
                """;

        var query = jdbc.sql(sql)
                .param("tenantId", tenantId)
                .param("limit", limit)
                .param("offset", offset);

        if (productId != null) {
            query.param("productId", productId);
        }

        return query.query(MOVEMENT_MAPPER).list();
    }
}
