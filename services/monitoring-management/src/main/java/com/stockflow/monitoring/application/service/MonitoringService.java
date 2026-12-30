package com.stockflow.monitoring.application.service;

import com.stockflow.monitoring.application.port.in.MonitoringUseCase;
import com.stockflow.monitoring.application.port.out.MonitoringRepository;
import com.stockflow.monitoring.application.port.out.ThresholdEvents;
import com.stockflow.monitoring.domain.model.ProductRule;
import com.stockflow.monitoring.domain.model.ProductStock;
import com.stockflow.monitoring.domain.model.Threshold;
import com.stockflow.monitoring.domain.model.ThresholdCrossing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

public class MonitoringService implements MonitoringUseCase {
    private final MonitoringRepository repository;
    private final ThresholdEvents events;
    private final Clock clock;

    public MonitoringService(MonitoringRepository repository, ThresholdEvents events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public void stockChanged(StockChange change) {
        UUID tenant = change.tenantId();
        UUID product = change.productId();
        repository.exclusively(tenant, () -> {
            Instant now = now();
            if (!repository.markProcessed(change.eventId(), now)) return null;

            var stock = repository.stock(tenant, product)
                    .map(known -> known.withQuantity(change.quantity()))
                    .orElseGet(() -> ProductStock.firstSeen(product, change.quantity()))
                    .withKnownNames(change.productName(), change.productSku());
            repository.saveStock(tenant, stock, now);

            var threshold = repository.rule(tenant, product).orElseGet(() -> settings(tenant));
            evaluate(tenant, stock, threshold, change.correlationId(), now);
            return null;
        });
    }

    @Override
    public Threshold settings(UUID tenant) {
        return repository.settings(tenant).orElse(Threshold.DEFAULT);
    }

    @Override
    public Threshold configure(UUID tenant, Threshold threshold) {
        return repository.exclusively(tenant, () -> {
            Instant now = now();
            UUID correlation = UUID.randomUUID();
            repository.saveSettings(tenant, threshold, now);
            repository.stockWithoutRule(tenant)
                    .forEach(stock -> evaluate(tenant, stock, threshold, correlation, now));
            return threshold;
        });
    }

    @Override
    public List<ProductRule> rules(UUID tenant, int limit, int offset) {
        requireValidPage(limit, offset);
        return repository.rules(tenant, limit, offset);
    }

    @Override
    public ProductRule saveRule(UUID tenant, UUID product, Threshold threshold) {
        return repository.exclusively(tenant, () -> {
            var rule = new ProductRule(product, threshold, now());
            repository.saveRule(tenant, rule);
            reevaluate(tenant, product, threshold, rule.updatedAt());
            return rule;
        });
    }

    @Override
    public void deleteRule(UUID tenant, UUID product) {
        repository.exclusively(tenant, () -> {
            repository.deleteRule(tenant, product);
            reevaluate(tenant, product, settings(tenant), now());
            return null;
        });
    }

    @Override
    public List<ProductView> products(UUID tenant, Boolean lowStock, int limit, int offset) {
        requireValidPage(limit, offset);
        return repository.products(tenant, lowStock, limit, offset);
    }

    private void reevaluate(UUID tenant, UUID product, Threshold threshold, Instant now) {
        repository.stock(tenant, product)
                .ifPresent(stock -> evaluate(tenant, stock, threshold, UUID.randomUUID(), now));
    }

    private void evaluate(UUID tenant, ProductStock stock, Threshold threshold, UUID correlation, Instant now) {
        stock.crossing(threshold).ifPresent(status -> {
            repository.saveStock(tenant, stock.withStatus(status), now);
            events.append(new ThresholdCrossing(tenant, stock.productId(), stock.name(), stock.sku(), status,
                    stock.quantity(), threshold, correlation, now));
        });
    }

    // PostgreSQL stores microseconds.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static void requireValidPage(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || offset > 10000) {
            throw new IllegalArgumentException("Invalid pagination");
        }
    }
}
