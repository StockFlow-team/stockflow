
package com.stockflow.catalog.application.port.in;

import com.stockflow.catalog.domain.model.Product;

import java.util.List;
import java.util.UUID;

public interface ProductUseCase {

    record ProductData(
            String sku,
            String name,
            String description,
            String category
    ) {
    }

    Product create(UUID tenantId, ProductData data);

    Product find(UUID tenantId, UUID productId);

    List<Product> list(
            UUID tenantId,
            int limit,
            int offset
    );

    Product update(
            UUID tenantId,
            UUID productId,
            ProductData data
    );

    void deactivate(UUID tenantId, UUID productId);
}
