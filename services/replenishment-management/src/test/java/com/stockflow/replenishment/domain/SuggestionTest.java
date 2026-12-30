package com.stockflow.replenishment.domain;

import com.stockflow.replenishment.domain.exception.SuggestionFinishedException;
import com.stockflow.replenishment.domain.model.ProductStock;
import com.stockflow.replenishment.domain.model.Suggestion;
import com.stockflow.replenishment.domain.model.TargetStock;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.stockflow.replenishment.domain.model.SuggestionStatus.ACCEPTED;
import static com.stockflow.replenishment.domain.model.SuggestionStatus.CLOSED;
import static com.stockflow.replenishment.domain.model.SuggestionStatus.DISMISSED;
import static com.stockflow.replenishment.domain.model.SuggestionStatus.PENDING;
import static com.stockflow.replenishment.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuggestionTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.randomUUID();
    private static final Instant T1 = Instant.parse("2026-12-30T15:00:01Z");
    private static final Instant T2 = T1.plusSeconds(1);
    private static final Instant T3 = T1.plusSeconds(2);

    private final Suggestion pending = suggestion(5, 10, 20);

    private static ProductStock low(long quantity, int threshold) {
        return ProductStock.firstSeen(PRODUCT, "Coffee", "C-1", quantity).withThreshold(REACHED, threshold);
    }

    private static Suggestion suggestion(long quantity, int threshold, int target) {
        return Suggestion.open(TENANT, low(quantity, threshold), new TargetStock(target), T1);
    }

    private static void assertUnits(Suggestion suggestion, int target, int units) {
        assertThat(suggestion.targetStock()).isEqualTo(target);
        assertThat(suggestion.suggestedUnits()).isEqualTo(units);
    }

    @Test
    void opensWithTheStateOfTheProduct() {
        assertThat(pending).isEqualTo(new Suggestion(pending.id(), TENANT, PRODUCT, "Coffee", "C-1", PENDING,
                5, 10, 20, 15, T1, T1, null, null, null));
        assertThat(pending.id()).isNotNull();
    }

    @Test
    void suggestsTheUnitsUpToTheTarget() {
        assertUnits(suggestion(0, 10, 20), 20, 20);
        assertUnits(suggestion(10, 10, 20), 20, 10);
        assertUnits(suggestion(0, 0, 1), 1, 1);
        assertUnits(suggestion(0, 0, 1_000_000_000), 1_000_000_000, 1_000_000_000);
    }

    @Test
    void theTargetIsAlwaysAboveTheThreshold() {
        assertUnits(suggestion(5, 19, 20), 20, 15);
        assertUnits(suggestion(5, 20, 20), 21, 16);
        assertUnits(suggestion(50, 50, 20), 51, 1);
        assertUnits(suggestion(0, 1_000_000_000, 1), 1_000_000_001, 1_000_000_001);
    }

    @Test
    void acceptsTargetsWithinTheRange() {
        assertThat(TargetStock.DEFAULT.value()).isEqualTo(20);
        assertThat(new TargetStock(1).value()).isEqualTo(1);
        assertThat(new TargetStock(1_000_000_000).value()).isEqualTo(1_000_000_000);
        for (int invalid : new int[]{0, -1, 1_000_000_001}) {
            assertThatThrownBy(() -> new TargetStock(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aPendingSuggestionFollowsTheStockAndTheTarget() {
        var changed = pending.recalculate(low(3, 10), new TargetStock(30), T2);
        assertThat(changed).isEqualTo(new Suggestion(pending.id(), TENANT, PRODUCT, "Coffee", "C-1", PENDING,
                3, 10, 30, 27, T1, T2, null, null, null));
        assertThat(changed.recalculate(low(3, 10), new TargetStock(30), T3)).isSameAs(changed);

        // The stock can exceed the target before the CLEARED event arrives.
        assertUnits(pending.recalculate(low(1_000_000_000_000L, 10), new TargetStock(20), T2), 20, 1);
    }

    @Test
    void aDecisionFreezesTheValuesAndCanBeRepeated() {
        var accepted = pending.accept("first", T2);
        assertThat(accepted).isEqualTo(new Suggestion(pending.id(), TENANT, PRODUCT, "Coffee", "C-1", ACCEPTED,
                5, 10, 20, 15, T1, T2, T2, "first", null));
        assertThat(accepted.accept("second", T3)).isSameAs(accepted);

        var dismissed = pending.dismiss("first", T2);
        assertThat(dismissed.status()).isEqualTo(DISMISSED);
        assertThat(dismissed.decidedBy()).isEqualTo("first");
        assertThat(dismissed.dismiss("second", T3)).isSameAs(dismissed);
    }

    @Test
    void closesOnlyWhilePending() {
        var closed = pending.close(T2);
        assertThat(closed).isEqualTo(new Suggestion(pending.id(), TENANT, PRODUCT, "Coffee", "C-1", CLOSED,
                5, 10, 20, 15, T1, T2, null, null, T2));
        for (var finished : List.of(pending.accept("user", T2), pending.dismiss("user", T2), closed)) {
            assertThat(finished.close(T3)).isSameAs(finished);
            assertThat(finished.recalculate(low(1, 10), new TargetStock(99), T3)).isSameAs(finished);
        }
    }

    @Test
    void rejectsAnyOtherChangeOfAFinishedSuggestion() {
        var accepted = pending.accept("user", T2);
        var dismissed = pending.dismiss("user", T2);
        var closed = pending.close(T2);
        assertThatThrownBy(() -> accepted.dismiss("user", T3)).isInstanceOf(SuggestionFinishedException.class);
        assertThatThrownBy(() -> dismissed.accept("user", T3)).isInstanceOf(SuggestionFinishedException.class);
        assertThatThrownBy(() -> closed.accept("user", T3)).isInstanceOf(SuggestionFinishedException.class);
        assertThatThrownBy(() -> closed.dismiss("user", T3)).isInstanceOf(SuggestionFinishedException.class);
    }
}
