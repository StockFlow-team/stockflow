package com.stockflow.monitoring.application.port.out;

import com.stockflow.monitoring.application.port.in.MonitoringUseCase.ProductView;
import com.stockflow.monitoring.domain.model.ProductRule;
import com.stockflow.monitoring.domain.model.ProductStock;
import com.stockflow.monitoring.domain.model.Threshold;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public interface MonitoringRepository {
    /** Runs the work in one transaction. Work of the same tenant never overlaps. */
    <T> T exclusively(UUID tenant, Supplier<T> work);

    /** Returns false when the event was already processed. */
    boolean markProcessed(UUID eventId, Instant now);

    Optional<Threshold> settings(UUID tenant);
    void saveSettings(UUID tenant, Threshold threshold, Instant now);

    Optional<Threshold> rule(UUID tenant, UUID product);
    List<ProductRule> rules(UUID tenant, int limit, int offset);
    void saveRule(UUID tenant, ProductRule rule);
    void deleteRule(UUID tenant, UUID product);

    Optional<ProductStock> stock(UUID tenant, UUID product);
    List<ProductStock> stockWithoutRule(UUID tenant);
    void saveStock(UUID tenant, ProductStock stock, Instant now);
    List<ProductView> products(UUID tenant, Boolean lowStock, int limit, int offset);
}
