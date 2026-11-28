
package com.stockflow.catalog.domain.model;

import com.stockflow.catalog.domain.exception.CatalogException;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public record Product(
        UUID id,
        UUID tenantId,
        String sku,
        String name,
        String description,
        String category,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        long version
) {

    public Product {
        Objects.requireNonNull(id, "Product ID is required");
        Objects.requireNonNull(tenantId, "Tenant ID is required");
        Objects.requireNonNull(createdAt, "Creation timestamp is required");
        Objects.requireNonNull(updatedAt, "Update timestamp is required");

        sku = normalizeSku(sku);
        name = requiredText(name, "Product name", 150);
        category = requiredText(category, "Category", 100);

        description = description == null ? "" : description.trim();

        if (description.length() > 1000) {
            throw new IllegalArgumentException(
                    "Description must not exceed 1000 characters"
            );
        }

        if (version < 0) {
            throw new IllegalArgumentException(
                    "Product version cannot be negative"
            );
        }
    }

    public static Product create(
            UUID tenantId,
            String sku,
            String name,
            String description,
            String category,
            Instant now
    ) {
        return new Product(
                UUID.randomUUID(),
                tenantId,
                sku,
                name,
                description,
                category,
                true,
                now,
                now,
                0
        );
    }

    public Product update(
            String sku,
            String name,
            String description,
            String category,
            Instant now
    ) {
        if (!active) {
            throw new CatalogException(
                    CatalogException.Code.INACTIVE_PRODUCT,
                    "Inactive products cannot be updated"
            );
        }

        return new Product(
                id,
                tenantId,
                sku,
                name,
                description,
                category,
                true,
                createdAt,
                now,
                version + 1
        );
    }

    public Product deactivate(Instant now) {
        if (!active) {
            return this;
        }

        return new Product(
                id,
                tenantId,
                sku,
                name,
                description,
                category,
                false,
                createdAt,
                now,
                version + 1
        );
    }

    private static String normalizeSku(String value) {
        String normalized = requiredText(value, "SKU", 64)
                .toUpperCase(Locale.ROOT);

        if (!normalized.matches("[A-Z0-9][A-Z0-9._-]{0,63}")) {
            throw new IllegalArgumentException(
                    "SKU contains unsupported characters"
            );
        }

        return normalized;
    }

    private static String requiredText(
            String value,
            String field,
            int maxLength
    ) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }

        String normalized = value.trim();

        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(
                    field + " must not exceed " + maxLength + " characters"
            );
        }

        return normalized;
    }
}
