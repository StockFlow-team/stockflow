package com.stockflow.expiration.domain.model;

public record ExpirationSettings(int warningDays) {
    public static final ExpirationSettings DEFAULT = new ExpirationSettings(7);

    public ExpirationSettings {
        if (warningDays < 1 || warningDays > 365) {
            throw new IllegalArgumentException("Warning days must be between 1 and 365");
        }
    }
}
