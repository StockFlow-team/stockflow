
package com.stockflow.catalog.domain;

import com.stockflow.catalog.domain.exception.CatalogException;
import com.stockflow.catalog.domain.model.Product;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class ProductTest {

    private static final UUID TENANT = UUID.randomUUID();

    private static final Instant NOW = Instant.parse(
        "2026-01-01T12:00:00Z"
    );

    @Test
    void shouldCreateActiveProductWithNormalizedSku() {
        Product product = Product.create(
            TENANT,
            "milk-001",
            "Whole Milk",
            "One-liter package",
            "Dairy",
            NOW
        );

        assertThat(product.id()).isNotNull();
        assertThat(product.tenantId()).isEqualTo(TENANT);
        assertThat(product.sku()).isEqualTo("MILK-001");
        assertThat(product.active()).isTrue();
        assertThat(product.version()).isZero();
    }

    @Test
    void shouldRejectBlankName() {
        assertThatThrownBy(() -> Product.create(
            TENANT,
            "MILK-001",
            " ",
            "",
            "Dairy",
            NOW
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectInvalidSku() {
        assertThatThrownBy(() -> Product.create(
            TENANT,
            "INVALID SKU!",
            "Milk",
            "",
            "Dairy",
            NOW
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldUpdateProductWithoutChangingOwnership() {
        Product original = Product.create(
            TENANT,
            "MILK-001",
            "Milk",
            "",
            "Dairy",
            NOW
        );

        Product updated = original.update(
            "MILK-002",
            "Whole Milk",
            "Updated description",
            "Dairy",
            NOW.plusSeconds(60)
        );

        assertThat(updated.id()).isEqualTo(original.id());
        assertThat(updated.tenantId()).isEqualTo(TENANT);
        assertThat(updated.sku()).isEqualTo("MILK-002");
        assertThat(updated.version()).isEqualTo(1);
        assertThat(original.sku()).isEqualTo("MILK-001");
    }

    @Test
    void shouldDeactivateProduct() {
        Product product = Product.create(
            TENANT,
            "MILK-001",
            "Milk",
            "",
            "Dairy",
            NOW
        );

        Product deactivated = product.deactivate(
            NOW.plusSeconds(60)
        );

        assertThat(deactivated.active()).isFalse();
        assertThat(deactivated.version()).isEqualTo(1);

        assertThat(
            deactivated.deactivate(NOW.plusSeconds(120))
        ).isSameAs(deactivated);
    }

    @Test
    void shouldRejectUpdatesToInactiveProducts() {
        Product product = Product.create(
            TENANT,
            "MILK-001",
            "Milk",
            "",
            "Dairy",
            NOW
        ).deactivate(NOW.plusSeconds(60));

        assertThatThrownBy(() -> product.update(
            "MILK-002",
            "Updated Milk",
            "",
            "Dairy",
            NOW.plusSeconds(120)
        )).isInstanceOf(CatalogException.class);
    }
}
