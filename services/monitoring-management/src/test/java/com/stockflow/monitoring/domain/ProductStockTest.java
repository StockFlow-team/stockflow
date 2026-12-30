package com.stockflow.monitoring.domain;

import com.stockflow.monitoring.domain.model.ProductStock;
import com.stockflow.monitoring.domain.model.Threshold;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.stockflow.monitoring.domain.model.ThresholdStatus.CLEARED;
import static com.stockflow.monitoring.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductStockTest {
    private static final Threshold TEN = new Threshold(10);
    private static final UUID PRODUCT = UUID.randomUUID();

    @Test
    void isLowBelowAndAtTheThreshold() {
        assertThat(TEN.isLow(9)).isTrue();
        assertThat(TEN.isLow(10)).isTrue();
        assertThat(TEN.isLow(11)).isFalse();
    }

    @Test
    void isLowOnlyWithoutStockWhenTheThresholdIsZero() {
        assertThat(new Threshold(0).isLow(0)).isTrue();
        assertThat(new Threshold(0).isLow(1)).isFalse();
    }

    @Test
    void acceptsThresholdsWithinTheRange() {
        assertThat(Threshold.DEFAULT.value()).isEqualTo(10);
        assertThat(new Threshold(1_000_000_000).value()).isEqualTo(1_000_000_000);
        assertThatThrownBy(() -> new Threshold(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Threshold(1_000_000_001)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void crossesWhenTheFirstKnownQuantityIsLow() {
        assertThat(ProductStock.firstSeen(PRODUCT, 10).crossing(TEN)).contains(REACHED);
        assertThat(ProductStock.firstSeen(PRODUCT, 11).crossing(TEN)).isEmpty();
    }

    @Test
    void anUnknownNameOrSkuKeepsTheKnownOne() {
        var known = ProductStock.firstSeen(PRODUCT, 5).withKnownNames("Coffee", "C-1");
        assertThat(known.withKnownNames(null, null)).isEqualTo(known);
        assertThat(known.withKnownNames("Tea", null)).isEqualTo(new ProductStock(PRODUCT, "Tea", "C-1", 5, false));
        assertThat(known.withQuantity(20).withStatus(REACHED))
                .isEqualTo(new ProductStock(PRODUCT, "Coffee", "C-1", 20, true));
    }

    @Test
    void crossesOnlyWhenTheStateChanges() {
        var low = ProductStock.firstSeen(PRODUCT, 5).withStatus(REACHED);
        assertThat(low.withQuantity(4).crossing(TEN)).isEmpty();
        assertThat(low.withQuantity(11).crossing(TEN)).contains(CLEARED);
        assertThat(low.crossing(new Threshold(4))).contains(CLEARED);

        var normal = low.withQuantity(11).withStatus(CLEARED);
        assertThat(normal.withQuantity(12).crossing(TEN)).isEmpty();
        assertThat(normal.withQuantity(10).crossing(TEN)).contains(REACHED);
        assertThat(normal.crossing(new Threshold(11))).contains(REACHED);
    }
}
