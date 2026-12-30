package com.stockflow.replenishment.domain.model;

import java.util.UUID;

/**
 * What the stock and threshold events said about a product. There is no order between
 * the two kinds, so each one owns its part: the quantity, name and SKU come from stock
 * events, and the low-stock state from threshold events.
 *
 * <p>A null name, SKU or threshold is unknown. "Suggested" tells whether the current
 * low-stock period already had a suggestion.
 */
public record ProductStock(UUID productId, String name, String sku, long quantity,
                           boolean lowStock, Integer threshold, boolean suggested) {

    /** Before its first threshold event, a product is not in low stock. */
    public static ProductStock firstSeen(UUID productId, String name, String sku, long quantity) {
        return new ProductStock(productId, name, sku, quantity, false, null, false);
    }

    /** An unknown name or SKU keeps the known one. */
    public ProductStock withStock(String newName, String newSku, long newQuantity) {
        return new ProductStock(productId, newName == null ? name : newName, newSku == null ? sku : newSku,
                newQuantity, lowStock, threshold, suggested);
    }

    /** Fills only an unknown name or SKU, because a threshold event can carry older ones than the last stock event. */
    public ProductStock withMissingNames(String otherName, String otherSku) {
        return new ProductStock(productId, name == null ? otherName : name, sku == null ? otherSku : sku,
                quantity, lowStock, threshold, suggested);
    }

    /** Leaving low stock ends the period, so the next one can have its own suggestion. */
    public ProductStock withThreshold(ThresholdStatus status, int newThreshold) {
        boolean low = status == ThresholdStatus.REACHED;
        return new ProductStock(productId, name, sku, quantity, low, newThreshold, low && suggested);
    }

    /**
     * A quantity above the threshold contradicts the low-stock state: the
     * stock event or the CLEARED event that explains it has not arrived yet.
     */
    public boolean needsSuggestion() {
        return lowStock && !suggested && quantity <= threshold;
    }

    public ProductStock withSuggestion() {
        return new ProductStock(productId, name, sku, quantity, lowStock, threshold, true);
    }
}
