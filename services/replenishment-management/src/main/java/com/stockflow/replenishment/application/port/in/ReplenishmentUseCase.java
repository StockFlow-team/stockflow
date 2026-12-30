package com.stockflow.replenishment.application.port.in;

import com.stockflow.replenishment.domain.model.ProductTarget;
import com.stockflow.replenishment.domain.model.Suggestion;
import com.stockflow.replenishment.domain.model.SuggestionStatus;
import com.stockflow.replenishment.domain.model.TargetStock;
import com.stockflow.replenishment.domain.model.ThresholdStatus;

import java.util.List;
import java.util.UUID;

public interface ReplenishmentUseCase {
    void stockChanged(StockChange change);
    void thresholdChanged(ThresholdChange change);

    TargetStock settings(UUID tenant);
    TargetStock configure(UUID tenant, TargetStock target);
    List<ProductTarget> targets(UUID tenant, int limit, int offset);
    ProductTarget saveTarget(UUID tenant, UUID product, TargetStock target);
    void deleteTarget(UUID tenant, UUID product);

    /** Newest first. A null status or product does not filter. */
    List<Suggestion> suggestions(UUID tenant, SuggestionStatus status, UUID product, int limit, int offset);
    Suggestion suggestion(UUID tenant, UUID id);
    Suggestion accept(UUID tenant, UUID id, String user);
    Suggestion dismiss(UUID tenant, UUID id, String user);

    /** A null product name or SKU is unknown. */
    record StockChange(UUID eventId, UUID tenantId, UUID productId, String productName, String productSku,
                       long quantity) {}

    /** A null product name or SKU is unknown. */
    record ThresholdChange(UUID eventId, UUID tenantId, UUID productId, String productName, String productSku,
                           ThresholdStatus status, long quantity, int threshold) {}
}
