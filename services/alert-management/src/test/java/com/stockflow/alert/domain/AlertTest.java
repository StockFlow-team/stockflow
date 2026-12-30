package com.stockflow.alert.domain;

import com.stockflow.alert.domain.exception.AlertResolvedException;
import com.stockflow.alert.domain.model.Alert;
import com.stockflow.alert.domain.model.AlertCondition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static com.stockflow.alert.domain.model.AlertStatus.ACKNOWLEDGED;
import static com.stockflow.alert.domain.model.AlertStatus.OPEN;
import static com.stockflow.alert.domain.model.AlertStatus.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlertTest {
    private static final Instant DETECTED = Instant.parse("2026-12-30T15:00:00Z");
    private static final Instant T1 = DETECTED.plusSeconds(1);
    private static final Instant T2 = DETECTED.plusSeconds(2);
    private static final Instant T3 = DETECTED.plusSeconds(3);

    private final Alert open = Alert.open(UUID.randomUUID(), UUID.randomUUID(), AlertCondition.LOW_STOCK,
            5, 10, DETECTED, T1);

    @Test
    void opensWithTheStateOfItsDetection() {
        assertThat(open.id()).isNotNull();
        assertThat(open.status()).isEqualTo(OPEN);
        assertThat(open.quantity()).isEqualTo(5);
        assertThat(open.threshold()).isEqualTo(10);
        assertThat(open.openedAt()).isEqualTo(DETECTED);
        assertThat(open.updatedAt()).isEqualTo(T1);
        assertThat(open.acknowledgedAt()).isNull();
        assertThat(open.acknowledgedBy()).isNull();
        assertThat(open.resolvedAt()).isNull();
    }

    @Test
    void acknowledgesAnOpenAlertOnlyOnce() {
        var acknowledged = open.acknowledge("first", T2);
        assertThat(acknowledged).isEqualTo(new Alert(open.id(), open.tenantId(), open.productId(), open.condition(),
                ACKNOWLEDGED, 5, 10, DETECTED, T2, "first", null, T2));
        assertThat(acknowledged.acknowledge("second", T3)).isSameAs(acknowledged);
    }

    @Test
    void resolvesAnOpenAlert() {
        assertThat(open.resolve(T2, T3)).isEqualTo(new Alert(open.id(), open.tenantId(), open.productId(),
                open.condition(), RESOLVED, 5, 10, DETECTED, null, null, T2, T3));
    }

    @Test
    void resolvesAnAcknowledgedAlertAndKeepsTheAcknowledgement() {
        var resolved = open.acknowledge("user", T1).resolve(T2, T3);
        assertThat(resolved.status()).isEqualTo(RESOLVED);
        assertThat(resolved.acknowledgedAt()).isEqualTo(T1);
        assertThat(resolved.acknowledgedBy()).isEqualTo("user");
        assertThat(resolved.resolvedAt()).isEqualTo(T2);
        assertThat(resolved.updatedAt()).isEqualTo(T3);
    }

    @Test
    void aResolvedAlertIsFinal() {
        var resolved = open.resolve(T1, T1);
        assertThat(resolved.resolve(T2, T3)).isSameAs(resolved);
        assertThatThrownBy(() -> resolved.acknowledge("user", T2)).isInstanceOf(AlertResolvedException.class);
    }
}
