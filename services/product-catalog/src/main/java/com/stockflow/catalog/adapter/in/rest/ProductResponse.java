
package com.stockflow.catalog.adapter.in.rest;

import com.stockflow.catalog.domain.model.Product;

import java.time.Instant;
import java.util.UUID;

public record ProductResponse(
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

    public static ProductResponse from(Product product) {
        return new ProductResponse(
                product.id(),
                product.tenantId(),
                product.sku(),
                product.name(),
                product.description(),
                product.category(),
                product.active(),
                product.createdAt(),
                product.updatedAt(),
                product.version()
        );
    }
}
