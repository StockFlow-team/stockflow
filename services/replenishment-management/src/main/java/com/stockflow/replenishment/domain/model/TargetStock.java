package com.stockflow.replenishment.domain.model;

/** The quantity that a product should have after restocking. */
public record TargetStock(int value) {
    public static final int MAX = 1_000_000_000;
    public static final TargetStock DEFAULT = new TargetStock(20);

    public TargetStock {
        if (value < 1 || value > MAX) {
            throw new IllegalArgumentException("Target stock must be between 1 and " + MAX);
        }
    }

    /** A target that does not exceed the threshold would leave the product in low stock. */
    public int above(int threshold) {
        return Math.max(value, threshold + 1);
    }
}
