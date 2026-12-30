package com.stockflow.notification.domain;

import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.LowStockNotification;
import com.stockflow.notification.domain.model.RetryPolicy;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.stockflow.notification.domain.model.DeliveryStatus.FAILED;
import static com.stockflow.notification.domain.model.DeliveryStatus.PENDING;
import static com.stockflow.notification.domain.model.DeliveryStatus.SENT;
import static com.stockflow.notification.domain.model.DeliveryStatus.SKIPPED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeliveryTest {
    private static final Instant NOW = Instant.parse("2026-12-30T15:00:00Z");
    private static final RetryPolicy POLICY = new RetryPolicy(List.of(Duration.ofSeconds(2), Duration.ofSeconds(5)));

    private final Delivery open = Delivery.open(new LowStockNotification(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), "Coffee", "C-1", 5, 10, NOW), NOW);

    @Test
    void waitsLongerAfterEachFailureUntilTheAttemptsEnd() {
        var first = open.attemptFailed("a@example.com", "First", POLICY, NOW);
        assertThat(first.status()).isEqualTo(PENDING);
        assertThat(first.isDue(NOW.plusMillis(1999))).isFalse();
        assertThat(first.isDue(NOW.plusSeconds(2))).isTrue();

        var second = first.attemptFailed("a@example.com", "Second", POLICY, NOW);
        assertThat(second.nextAttemptAt()).isEqualTo(NOW.plusSeconds(5));

        var third = second.attemptFailed("b@example.com", "Third", POLICY, NOW);
        assertThat(third.status()).isEqualTo(FAILED);
        assertThat(third.attempts()).isEqualTo(3);
        assertThat(third.lastError()).isEqualTo("Third");
        assertThat(third.recipientEmail()).isEqualTo("b@example.com");
        assertThat(third.nextAttemptAt()).isNull();
        assertThat(third.isDue(NOW.plusSeconds(60))).isFalse();

        var restarted = third.restart(NOW);
        assertThat(restarted.status()).isEqualTo(PENDING);
        assertThat(restarted.attempts()).isZero();
        assertThat(restarted.isDue(NOW)).isTrue();
    }

    @Test
    void recordsASuccessWithItsAttempt() {
        var sent = open.attemptFailed("a@example.com", "First", POLICY, NOW)
                .sent("a@example.com", NOW.plusSeconds(3), NOW.plusSeconds(4));
        assertThat(sent.status()).isEqualTo(SENT);
        assertThat(sent.attempts()).isEqualTo(2);
        assertThat(sent.sentAt()).isEqualTo(NOW.plusSeconds(3));
        assertThat(sent.updatedAt()).isEqualTo(NOW.plusSeconds(4));
        assertThat(sent.isDue(NOW.plusSeconds(60))).isFalse();
    }

    @Test
    void aSkippedDeliveryUsesNoAttempt() {
        var skipped = open.skipped(NOW);
        assertThat(skipped.status()).isEqualTo(SKIPPED);
        assertThat(skipped.attempts()).isZero();
        assertThat(skipped.isDue(NOW)).isFalse();
    }

    @Test
    void acceptsAPolicyWithoutRetriesButNoNegativeWait() {
        assertThat(open.attemptFailed("a@example.com", "Only", new RetryPolicy(List.of()), NOW).status())
                .isEqualTo(FAILED);
        assertThatThrownBy(() -> new RetryPolicy(List.of(Duration.ofSeconds(-1))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
