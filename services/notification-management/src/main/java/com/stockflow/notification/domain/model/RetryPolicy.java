package com.stockflow.notification.domain.model;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** The waits between the attempts of one round. */
public record RetryPolicy(List<Duration> delays) {
    public RetryPolicy {
        delays = List.copyOf(delays);
        if (delays.stream().anyMatch(Duration::isNegative)) {
            throw new IllegalArgumentException("A retry delay cannot be negative");
        }
    }

    /** The wait after this many failed attempts, or empty when no attempt is left. */
    Optional<Duration> delayAfter(int attempts) {
        return attempts > delays.size() ? Optional.empty() : Optional.of(delays.get(attempts - 1));
    }
}
