
package com.stockflow.catalog.application.port.out;

import com.stockflow.catalog.domain.model.Product;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository {

    Product insert(Product product);

    Optional<Product> findById(
            UUID tenantId,
            UUID productId
    );

    List<Product> findAll(
            UUID tenantId,
            int limit,
            int offset
    );

    Product update(
            Product product,
            long expectedVersion
    );
}
