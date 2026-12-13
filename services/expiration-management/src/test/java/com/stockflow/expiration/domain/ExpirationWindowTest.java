package com.stockflow.expiration.domain;

import com.stockflow.expiration.domain.model.*;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.UUID;

import static com.stockflow.expiration.domain.model.ExpirationStatus.*;
import static org.assertj.core.api.Assertions.*;

class ExpirationWindowTest {
    @Test
    void classifiesAtTheLocalDayBoundaryIncludingTheLastWarningDay() {
        var clock = Clock.fixed(Instant.parse("2026-03-01T04:59:59Z"), ZoneId.of("America/Guayaquil"));
        var window = ExpirationWindow.at(clock, ExpirationSettings.DEFAULT);
        var today = LocalDate.of(2026, 2, 28);
        assertThat(window.asOf()).isEqualTo(today);
        assertThat(window.classify(today.minusDays(1))).isEqualTo(EXPIRED);
        assertThat(window.classify(today)).isEqualTo(EXPIRES_TODAY);
        assertThat(window.classify(today.plusDays(1))).isEqualTo(EXPIRING_SOON);
        assertThat(window.classify(today.plusDays(7))).isEqualTo(EXPIRING_SOON);
        assertThat(window.classify(today.plusDays(8))).isEqualTo(VALID);

        var details = new BatchDetails(new BatchCode("lot"), null, today.minusDays(1));
        var closed = new ProductBatch(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                details, clock.instant(), clock.instant(), clock.instant());
        assertThat(closed.status(window)).isEqualTo(CLOSED);
    }

    @Test
    void validatesDatesCodesAndThresholds() {
        var date = LocalDate.of(2026, 12, 1);
        var code = new BatchCode("  lot_A-2.0 ");
        assertThat(code.value()).isEqualTo("LOT_A-2.0");
        assertThatCode(() -> new BatchDetails(code, date, date)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new BatchDetails(code, date.plusDays(1), date))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BatchCode("a b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpirationSettings(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpirationSettings(366)).isInstanceOf(IllegalArgumentException.class);
    }
}
