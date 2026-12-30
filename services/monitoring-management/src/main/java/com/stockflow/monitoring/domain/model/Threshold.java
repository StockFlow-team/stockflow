package com.stockflow.monitoring.domain.model;

public record Threshold(int value) {
    public static final int MAX = 1_000_000_000;
    public static final Threshold DEFAULT = new Threshold(10);

    public Threshold {
        if (value < 0 || value > MAX) {
            throw new IllegalArgumentException("Threshold must be between 0 and " + MAX);
        }
    }

    public boolean isLow(long quantity) {
        return quantity <= value;
    }
}
