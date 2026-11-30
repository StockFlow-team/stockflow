
package com.stockflow.catalog.application;

import com.stockflow.catalog.application.port.in.ProductUseCase;
import com.stockflow.catalog.application.port.out.ProductRepository;
import com.stockflow.catalog.application.service.ProductService;
import com.stockflow.catalog.domain.exception.CatalogException;
import com.stockflow.catalog.domain.model.Product;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductServiceTest {

    private ProductRepository repository;
    private ProductUseCase useCase;

    private final UUID tenantId = UUID.randomUUID();

    private final Instant now =
        Instant.parse("2026-01-01T12:00:00Z");

    @BeforeEach
    void setUp() {
        repository = mock(ProductRepository.class);

        useCase = new ProductService(
            repository,
            Clock.fixed(now, ZoneOffset.UTC)
        );
    }

    @Test
    void shouldPersistNewProduct() {
        when(repository.insert(any(Product.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        Product result = useCase.create(
            tenantId,
            new ProductUseCase.ProductData(
                "rice-001",
                "Rice",
                "One kilogram",
                "Groceries"
            )
        );

        assertThat(result.tenantId()).isEqualTo(tenantId);
        assertThat(result.sku()).isEqualTo("RICE-001");

        verify(repository).insert(any(Product.class));
    }

    @Test
    void shouldScopeProductLookupByTenant() {
        UUID productId = UUID.randomUUID();

        when(repository.findById(tenantId, productId))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
            useCase.find(tenantId, productId)
        ).isInstanceOf(CatalogException.class);

        verify(repository).findById(tenantId, productId);
    }

    @Test
    void shouldRejectInvalidPagination() {
        assertThatThrownBy(() ->
            useCase.list(tenantId, 101, 0)
        ).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(repository);
    }

    @Test
    void shouldUseExpectedVersionWhenUpdating() {
        Product product = Product.create(
            tenantId,
            "RICE-001",
            "Rice",
            "",
            "Groceries",
            now
        );

        when(repository.findById(tenantId, product.id()))
            .thenReturn(Optional.of(product));

        when(repository.update(any(Product.class), eq(0L)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        Product updated = useCase.update(
            tenantId,
            product.id(),
            new ProductUseCase.ProductData(
                "RICE-001",
                "White Rice",
                "Updated description",
                "Groceries"
            )
        );

        assertThat(updated.name()).isEqualTo("White Rice");
        assertThat(updated.version()).isEqualTo(1);

        verify(repository).update(any(Product.class), eq(0L));
    }
}
