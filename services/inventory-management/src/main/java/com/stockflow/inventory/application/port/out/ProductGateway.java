package com.stockflow.inventory.application.port.out;

import com.stockflow.inventory.domain.model.CatalogProduct;

import java.util.UUID;

public interface ProductGateway {

    CatalogProduct find(
            UUID tenantId,
            UUID productId
    );
}
