package com.stockflow.inventory.domain.model;

/**
 * What Product Catalog answers about a product. The name and the SKU are only
 * informative, so a value outside the limits of the catalog becomes null, which
 * means unknown, instead of blocking the movement.
 */
public record CatalogProduct(
        boolean active,
        String name,
        String sku
) {

    private static final int MAX_NAME_LENGTH = 150;
    private static final int MAX_SKU_LENGTH = 64;

    public CatalogProduct {
        name = known(name, MAX_NAME_LENGTH);
        sku = known(sku, MAX_SKU_LENGTH);
    }

    private static String known(String value, int maxLength) {
        return value == null
                || value.isBlank()
                || value.length() > maxLength
                ? null
                : value;
    }
}
