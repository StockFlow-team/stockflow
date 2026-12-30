package com.stockflow.replenishment.domain.model;

import com.stockflow.replenishment.domain.exception.SuggestionFinishedException;

import java.time.Instant;
import java.util.UUID;

/**
 * How many units to restock in one low-stock period of a product. The target is the
 * effective one. A transition that changes nothing returns the same instance.
 */
public record Suggestion(UUID id, UUID tenantId, UUID productId, String productName, String productSku,
                         SuggestionStatus status, long quantity, int threshold, int targetStock, int suggestedUnits,
                         Instant createdAt, Instant updatedAt, Instant decidedAt, String decidedBy, Instant closedAt) {

    public static Suggestion open(UUID tenantId, ProductStock stock, TargetStock target, Instant now) {
        return calculate(UUID.randomUUID(), tenantId, stock, target, now, now);
    }

    /** Follows the stock and the target while the user has not decided. */
    public Suggestion recalculate(ProductStock stock, TargetStock target, Instant now) {
        if (status != SuggestionStatus.PENDING) return this;
        var unchanged = calculate(id, tenantId, stock, target, createdAt, updatedAt).equals(this);
        return unchanged ? this : calculate(id, tenantId, stock, target, createdAt, now);
    }

    public Suggestion accept(String user, Instant now) {
        return decide(SuggestionStatus.ACCEPTED, user, now);
    }

    public Suggestion dismiss(String user, Instant now) {
        return decide(SuggestionStatus.DISMISSED, user, now);
    }

    public Suggestion close(Instant now) {
        return status == SuggestionStatus.PENDING ? finish(SuggestionStatus.CLOSED, now, null, null, now) : this;
    }

    private Suggestion decide(SuggestionStatus decision, String user, Instant now) {
        if (status == decision) return this;
        if (status != SuggestionStatus.PENDING) throw new SuggestionFinishedException();
        return finish(decision, now, now, user, null);
    }

    private static Suggestion calculate(UUID id, UUID tenantId, ProductStock stock, TargetStock target,
                                        Instant createdAt, Instant updatedAt) {
        int effective = target.above(stock.threshold());
        int units = (int) Math.max(1, effective - stock.quantity());
        return new Suggestion(id, tenantId, stock.productId(), stock.name(), stock.sku(), SuggestionStatus.PENDING,
                stock.quantity(), stock.threshold(), effective, units, createdAt, updatedAt, null, null, null);
    }

    private Suggestion finish(SuggestionStatus result, Instant now, Instant decided, String user, Instant closed) {
        return new Suggestion(id, tenantId, productId, productName, productSku, result, quantity, threshold,
                targetStock, suggestedUnits, createdAt, now, decided, user, closed);
    }
}
