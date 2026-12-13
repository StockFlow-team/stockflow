package com.stockflow.expiration.application.port.out;

import com.stockflow.expiration.domain.model.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface BatchRepository {
    ProductBatch insert(UUID tenant, UUID product, BatchDetails details);
    Optional<ProductBatch> find(UUID tenant, UUID id);
    List<ProductBatch> list(UUID tenant, UUID product, ExpirationStatus status,
                            ExpirationWindow window, int limit, int offset);
    Optional<ProductBatch> updateOpen(UUID tenant, UUID id, BatchDetails details);
    Optional<ProductBatch> closeOpen(UUID tenant, UUID id);
    ExpirationSettings settings(UUID tenant);
    void configure(UUID tenant, ExpirationSettings settings);
    Map<ExpirationStatus, Long> counts(UUID tenant, ExpirationWindow window);
}
