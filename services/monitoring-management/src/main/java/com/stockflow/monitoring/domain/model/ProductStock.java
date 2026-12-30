package com.stockflow.monitoring.domain.model;

import java.util.Optional;
import java.util.UUID;

/**
 * Last known quantity of a product and the low-stock state already announced for it.
 * A null name or SKU is unknown.
 */
public record ProductStock(UUID productId, String name, String sku, long quantity, boolean lowStock) {

    /** An unknown product starts as not low, so a low first quantity is a crossing. */
    public static ProductStock firstSeen(UUID productId, long quantity) {
        return new ProductStock(productId, null, null, quantity, false);
    }

    public ProductStock withQuantity(long newQuantity) {
        return new ProductStock(productId, name, sku, newQuantity, lowStock);
    }

    /** An unknown value keeps the one already known. */
    public ProductStock withKnownNames(String newName, String newSku) {
        return new ProductStock(productId, newName == null ? name : newName, newSku == null ? sku : newSku,
                quantity, lowStock);
    }

    public ProductStock withStatus(ThresholdStatus status) {
        return new ProductStock(productId, name, sku, quantity, status == ThresholdStatus.REACHED);
    }

    /** The crossing to announce, or empty when the low-stock state stays the same. */
    public Optional<ThresholdStatus> crossing(Threshold threshold) {
        boolean low = threshold.isLow(quantity);
        if (low == lowStock) return Optional.empty();
        return Optional.of(low ? ThresholdStatus.REACHED : ThresholdStatus.CLEARED);
    }
}
