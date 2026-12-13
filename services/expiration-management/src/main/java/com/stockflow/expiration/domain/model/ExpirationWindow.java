package com.stockflow.expiration.domain.model;

import java.time.Clock;
import java.time.LocalDate;

public record ExpirationWindow(LocalDate asOf, ExpirationSettings settings) {

    public static ExpirationWindow at(Clock clock, ExpirationSettings settings) {
        return new ExpirationWindow(LocalDate.now(clock), settings);
    }

    // Inclusive date bounds shared by individual responses, SQL filters and counts.
    public Dates dates(ExpirationStatus status) {
        LocalDate through = asOf.plusDays(settings.warningDays());
        return switch (status) {
            case EXPIRED -> new Dates(null, asOf.minusDays(1));
            case EXPIRES_TODAY -> new Dates(asOf, asOf);
            case EXPIRING_SOON -> new Dates(asOf.plusDays(1), through);
            case VALID -> new Dates(through.plusDays(1), null);
            case CLOSED -> throw new IllegalArgumentException("Closed batches have no date range");
        };
    }

    public ExpirationStatus classify(LocalDate expiresOn) {
        for (ExpirationStatus status : ExpirationStatus.values()) {
            if (status != ExpirationStatus.CLOSED && dates(status).contains(expiresOn)) {
                return status;
            }
        }
        throw new IllegalStateException("Unclassified expiration date");
    }

    public record Dates(LocalDate from, LocalDate through) {
        public boolean contains(LocalDate date) {
            return (from == null || !date.isBefore(from)) && (through == null || !date.isAfter(through));
        }
    }
}
