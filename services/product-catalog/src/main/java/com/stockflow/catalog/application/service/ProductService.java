
package com.stockflow.catalog.application.service;

import com.stockflow.catalog.application.port.in.ProductUseCase;
import com.stockflow.catalog.application.port.out.ProductRepository;
import com.stockflow.catalog.domain.exception.CatalogException;
import com.stockflow.catalog.domain.model.Product;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class ProductService implements ProductUseCase {

    private final ProductRepository repository;
    private final Clock clock;

    public ProductService(
            ProductRepository repository,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Product create(UUID tenantId, ProductData data) {
        Product product = Product.create(
                tenantId,
                data.sku(),
                data.name(),
                data.description(),
                data.category(),
                clock.instant().truncatedTo(ChronoUnit.MICROS)
        );

        return repository.insert(product);
    }

    @Override
    public Product find(UUID tenantId, UUID productId) {
        return repository.findById(tenantId, productId)
                .orElseThrow(() -> new CatalogException(
                        CatalogException.Code.PRODUCT_NOT_FOUND,
                        "Product was not found"
                ));
    }

    @Override
    public List<Product> list(
            UUID tenantId,
            int limit,
            int offset
    ) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException(
                    "Limit must be between 1 and 100"
            );
        }

        if (offset < 0 || offset > 10000) {
            throw new IllegalArgumentException(
                    "Offset must be between 0 and 10000"
            );
        }

        return repository.findAll(
                tenantId,
                limit,
                offset
        );
    }

    @Override
    public Product update(
            UUID tenantId,
            UUID productId,
            ProductData data
    ) {
        Product current = find(tenantId, productId);

        Product updated = current.update(
                data.sku(),
                data.name(),
                data.description(),
                data.category(),
                clock.instant().truncatedTo(ChronoUnit.MICROS)
        );

        return repository.update(
                updated,
                current.version()
        );
    }

    @Override
    public void deactivate(
            UUID tenantId,
            UUID productId
    ) {
        Product current = find(tenantId, productId);

        if (!current.active()) {
            return;
        }

        Product deactivated = current.deactivate(
                clock.instant().truncatedTo(ChronoUnit.MICROS)
        );

        repository.update(
                deactivated,
                current.version()
        );
    }
}
