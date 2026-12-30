package com.stockflow.replenishment.application.service;

import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase;
import com.stockflow.replenishment.application.port.out.ReplenishmentRepository;
import com.stockflow.replenishment.domain.exception.SuggestionNotFoundException;
import com.stockflow.replenishment.domain.model.ProductStock;
import com.stockflow.replenishment.domain.model.ProductTarget;
import com.stockflow.replenishment.domain.model.Suggestion;
import com.stockflow.replenishment.domain.model.SuggestionStatus;
import com.stockflow.replenishment.domain.model.TargetStock;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

public class ReplenishmentService implements ReplenishmentUseCase {
    private final ReplenishmentRepository repository;
    private final Clock clock;

    public ReplenishmentService(ReplenishmentRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public void stockChanged(StockChange change) {
        var first = ProductStock.firstSeen(change.productId(), change.productName(), change.productSku(),
                change.quantity());
        process(change.eventId(), change.tenantId(), first,
                stock -> stock.withStock(change.productName(), change.productSku(), change.quantity()));
    }

    @Override
    public void thresholdChanged(ThresholdChange change) {
        // The quantity of this event only serves a product that no event described before.
        var first = ProductStock.firstSeen(change.productId(), change.productName(), change.productSku(),
                change.quantity());
        process(change.eventId(), change.tenantId(), first,
                stock -> stock.withMissingNames(change.productName(), change.productSku())
                        .withThreshold(change.status(), change.threshold()));
    }

    @Override
    public TargetStock settings(UUID tenant) {
        return repository.settings(tenant).orElse(TargetStock.DEFAULT);
    }

    @Override
    public TargetStock configure(UUID tenant, TargetStock target) {
        return repository.exclusively(tenant, () -> {
            Instant now = now();
            repository.saveSettings(tenant, target, now);
            repository.pendingWithDefaultTarget(tenant).forEach(pending -> recalculate(pending, target, now));
            return target;
        });
    }

    @Override
    public List<ProductTarget> targets(UUID tenant, int limit, int offset) {
        requireValidPage(limit, offset);
        return repository.targets(tenant, limit, offset);
    }

    @Override
    public ProductTarget saveTarget(UUID tenant, UUID product, TargetStock target) {
        return repository.exclusively(tenant, () -> {
            var saved = new ProductTarget(product, target, now());
            repository.saveTarget(tenant, saved);
            repository.pending(tenant, product)
                    .ifPresent(pending -> recalculate(pending, target, saved.updatedAt()));
            return saved;
        });
    }

    @Override
    public void deleteTarget(UUID tenant, UUID product) {
        repository.exclusively(tenant, () -> {
            repository.deleteTarget(tenant, product);
            repository.pending(tenant, product)
                    .ifPresent(pending -> recalculate(pending, settings(tenant), now()));
            return null;
        });
    }

    @Override
    public List<Suggestion> suggestions(UUID tenant, SuggestionStatus status, UUID product, int limit, int offset) {
        requireValidPage(limit, offset);
        return repository.list(tenant, status, product, limit, offset);
    }

    @Override
    public Suggestion suggestion(UUID tenant, UUID id) {
        return repository.find(tenant, id).orElseThrow(SuggestionNotFoundException::new);
    }

    @Override
    public Suggestion accept(UUID tenant, UUID id, String user) {
        return decide(tenant, id, (suggestion, now) -> suggestion.accept(user, now));
    }

    @Override
    public Suggestion dismiss(UUID tenant, UUID id, String user) {
        return decide(tenant, id, (suggestion, now) -> suggestion.dismiss(user, now));
    }

    private Suggestion decide(UUID tenant, UUID id, BiFunction<Suggestion, Instant, Suggestion> decision) {
        return repository.exclusively(tenant, () -> {
            var suggestion = suggestion(tenant, id);
            return save(suggestion, decision.apply(suggestion, now()));
        });
    }

    private void process(UUID eventId, UUID tenant, ProductStock first, UnaryOperator<ProductStock> change) {
        repository.exclusively(tenant, () -> {
            Instant now = now();
            if (!repository.markProcessed(eventId, now)) return null;

            var stock = change.apply(repository.stock(tenant, first.productId()).orElse(first));
            repository.saveStock(tenant, evaluate(tenant, stock, now), now);
            return null;
        });
    }

    private ProductStock evaluate(UUID tenant, ProductStock stock, Instant now) {
        if (stock.needsSuggestion()) {
            repository.insert(Suggestion.open(tenant, stock, targetOf(tenant, stock.productId()), now));
            return stock.withSuggestion();
        }
        repository.pending(tenant, stock.productId()).ifPresent(pending -> save(pending, stock.lowStock()
                ? pending.recalculate(stock, targetOf(tenant, stock.productId()), now)
                : pending.close(now)));
        return stock;
    }

    private void recalculate(Suggestion pending, TargetStock target, Instant now) {
        // Every suggestion comes from a known product.
        var stock = repository.stock(pending.tenantId(), pending.productId()).orElseThrow();
        save(pending, pending.recalculate(stock, target, now));
    }

    private Suggestion save(Suggestion current, Suggestion updated) {
        if (updated != current) repository.update(updated);
        return updated;
    }

    private TargetStock targetOf(UUID tenant, UUID product) {
        return repository.target(tenant, product).orElseGet(() -> settings(tenant));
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
