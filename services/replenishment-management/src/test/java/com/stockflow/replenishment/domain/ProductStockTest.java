package com.stockflow.replenishment.domain;

import com.stockflow.replenishment.domain.model.ProductStock;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.stockflow.replenishment.domain.model.ThresholdStatus.CLEARED;
import static com.stockflow.replenishment.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;

class ProductStockTest {
    private final ProductStock known = ProductStock.firstSeen(UUID.randomUUID(), "Coffee", null, 10);

    @Test
    void needsASuggestionOnlyInLowStockAtOrBelowTheThreshold() {
        assertThat(known.needsSuggestion()).isFalse();
        var low = known.withThreshold(REACHED, 10);
        assertThat(low.needsSuggestion()).isTrue();
        assertThat(low.withStock(null, null, 11).needsSuggestion()).isFalse();
        assertThat(low.withThreshold(CLEARED, 9).needsSuggestion()).isFalse();
    }

    @Test
    void needsOneSuggestionPerPeriod() {
        var suggested = known.withThreshold(REACHED, 10).withSuggestion();
        assertThat(suggested.needsSuggestion()).isFalse();
        assertThat(suggested.withStock(null, null, 1).needsSuggestion()).isFalse();
        assertThat(suggested.withThreshold(REACHED, 12).needsSuggestion()).isFalse();
        assertThat(suggested.withThreshold(CLEARED, 9).withThreshold(REACHED, 10).needsSuggestion()).isTrue();
    }

    @Test
    void stockEventsOwnTheNames() {
        var renamed = known.withStock("Tea", null, 5).withMissingNames("Coffee", "C-1");
        assertThat(renamed.name()).isEqualTo("Tea");
        assertThat(renamed.sku()).isEqualTo("C-1");
        assertThat(renamed.withStock(null, null, 5)).isEqualTo(renamed);
        assertThat(renamed.withMissingNames(null, null)).isEqualTo(renamed);
    }
}
