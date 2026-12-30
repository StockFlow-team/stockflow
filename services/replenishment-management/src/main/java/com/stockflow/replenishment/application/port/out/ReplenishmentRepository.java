package com.stockflow.replenishment.application.port.out;

import com.stockflow.replenishment.domain.model.ProductStock;
import com.stockflow.replenishment.domain.model.ProductTarget;
import com.stockflow.replenishment.domain.model.Suggestion;
import com.stockflow.replenishment.domain.model.SuggestionStatus;
import com.stockflow.replenishment.domain.model.TargetStock;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public interface ReplenishmentRepository {
    /** Runs the work in one transaction. Work of the same tenant never overlaps. */
    <T> T exclusively(UUID tenant, Supplier<T> work);

    /** Returns false when the event was already processed. */
    boolean markProcessed(UUID eventId, Instant now);

    Optional<TargetStock> settings(UUID tenant);
    void saveSettings(UUID tenant, TargetStock target, Instant now);

    Optional<TargetStock> target(UUID tenant, UUID product);
    List<ProductTarget> targets(UUID tenant, int limit, int offset);
    void saveTarget(UUID tenant, ProductTarget target);
    void deleteTarget(UUID tenant, UUID product);

    Optional<ProductStock> stock(UUID tenant, UUID product);
    void saveStock(UUID tenant, ProductStock stock, Instant now);

    /** The pending suggestion of a product, of which there is at most one. */
    Optional<Suggestion> pending(UUID tenant, UUID product);

    /** The pending suggestions of the products without their own target. */
    List<Suggestion> pendingWithDefaultTarget(UUID tenant);

    Optional<Suggestion> find(UUID tenant, UUID id);
    List<Suggestion> list(UUID tenant, SuggestionStatus status, UUID product, int limit, int offset);
    void insert(Suggestion suggestion);
    void update(Suggestion suggestion);
}
