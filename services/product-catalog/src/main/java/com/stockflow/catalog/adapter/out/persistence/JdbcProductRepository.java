
package com.stockflow.catalog.adapter.out.persistence;

import com.stockflow.catalog.application.port.out.ProductRepository;
import com.stockflow.catalog.domain.exception.CatalogException;
import com.stockflow.catalog.domain.model.Product;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcProductRepository implements ProductRepository {

    private final JdbcClient jdbc;

    public JdbcProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<Product> PRODUCT_MAPPER =
            (rs, rowNum) -> new Product(
                    rs.getObject("id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getString("sku"),
                    rs.getString("name"),
                    rs.getString("description"),
                    rs.getString("category"),
                    rs.getBoolean("active"),
                    rs.getObject("created_at", OffsetDateTime.class)
                            .toInstant(),
                    rs.getObject("updated_at", OffsetDateTime.class)
                            .toInstant(),
                    rs.getLong("version")
            );

    @Override
    public Product insert(Product product) {
        try {
            jdbc.sql("""
                    INSERT INTO products (
                        id,
                        tenant_id,
                        sku,
                        name,
                        description,
                        category,
                        active,
                        created_at,
                        updated_at,
                        version
                    )
                    VALUES (
                        :id,
                        :tenantId,
                        :sku,
                        :name,
                        :description,
                        :category,
                        :active,
                        :createdAt,
                        :updatedAt,
                        :version
                    )
                    """)
                    .param("id", product.id())
                    .param("tenantId", product.tenantId())
                    .param("sku", product.sku())
                    .param("name", product.name())
                    .param("description", product.description())
                    .param("category", product.category())
                    .param("active", product.active())
                    .param(
                            "createdAt",
                            product.createdAt().atOffset(ZoneOffset.UTC)
                    )
                    .param(
                            "updatedAt",
                            product.updatedAt().atOffset(ZoneOffset.UTC)
                    )
                    .param("version", product.version())
                    .update();

            return product;

        } catch (DuplicateKeyException exception) {
            throw duplicateSku();
        }
    }

    @Override
    public Optional<Product> findById(
            UUID tenantId,
            UUID productId
    ) {
        return jdbc.sql("""
                SELECT *
                FROM products
                WHERE tenant_id = :tenantId
                  AND id = :productId
                """)
                .param("tenantId", tenantId)
                .param("productId", productId)
                .query(PRODUCT_MAPPER)
                .optional();
    }

    @Override
    public List<Product> findAll(
            UUID tenantId,
            int limit,
            int offset
    ) {
        return jdbc.sql("""
                SELECT *
                FROM products
                WHERE tenant_id = :tenantId
                ORDER BY created_at DESC, id DESC
                LIMIT :limit
                OFFSET :offset
                """)
                .param("tenantId", tenantId)
                .param("limit", limit)
                .param("offset", offset)
                .query(PRODUCT_MAPPER)
                .list();
    }

    @Override
    public Product update(
            Product product,
            long expectedVersion
    ) {
        try {
            int affectedRows = jdbc.sql("""
                    UPDATE products
                    SET sku = :sku,
                        name = :name,
                        description = :description,
                        category = :category,
                        active = :active,
                        updated_at = :updatedAt,
                        version = :version
                    WHERE id = :id
                      AND tenant_id = :tenantId
                      AND version = :expectedVersion
                    """)
                    .param("id", product.id())
                    .param("tenantId", product.tenantId())
                    .param("sku", product.sku())
                    .param("name", product.name())
                    .param("description", product.description())
                    .param("category", product.category())
                    .param("active", product.active())
                    .param(
                            "updatedAt",
                            product.updatedAt().atOffset(ZoneOffset.UTC)
                    )
                    .param("version", product.version())
                    .param("expectedVersion", expectedVersion)
                    .update();

            if (affectedRows == 0) {
                throw new CatalogException(
                        CatalogException.Code.CONCURRENT_MODIFICATION,
                        "Product was modified by another operation"
                );
            }

            return product;

        } catch (DuplicateKeyException exception) {
            throw duplicateSku();
        }
    }

    private CatalogException duplicateSku() {
        return new CatalogException(
                CatalogException.Code.DUPLICATE_SKU,
                "A product with this SKU already exists for the tenant"
        );
    }
}
