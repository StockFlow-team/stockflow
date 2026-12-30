package com.stockflow.monitoring.application.port.in;

import com.stockflow.monitoring.domain.model.ProductRule;
import com.stockflow.monitoring.domain.model.Threshold;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface MonitoringUseCase {
    void stockChanged(StockChange change);
    Threshold settings(UUID tenant);
    Threshold configure(UUID tenant, Threshold threshold);
    List<ProductRule> rules(UUID tenant, int limit, int offset);
    ProductRule saveRule(UUID tenant, UUID product, Threshold threshold);
    void deleteRule(UUID tenant, UUID product);
    List<ProductView> products(UUID tenant, Boolean lowStock, int limit, int offset);

    /** A null product name or SKU is unknown. */
    record StockChange(UUID eventId, UUID tenantId, UUID correlationId, UUID productId,
                       String productName, String productSku, long quantity) {}

    /** The threshold is the effective one: the product rule or the tenant default. */
    record ProductView(UUID productId, long quantity, Threshold threshold, boolean lowStock, Instant updatedAt) {}
}
