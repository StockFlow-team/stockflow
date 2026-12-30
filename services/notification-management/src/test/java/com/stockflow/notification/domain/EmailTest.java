package com.stockflow.notification.domain;

import com.stockflow.notification.domain.model.Email;
import com.stockflow.notification.domain.model.LowStockNotification;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EmailTest {
    private static final UUID PRODUCT = UUID.randomUUID();

    private static Email email(String name, String sku) {
        return Email.lowStock(new LowStockNotification(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), PRODUCT,
                name, sku, 5, 10, Instant.parse("2026-12-30T23:04:05.123456Z")), "a@example.com");
    }

    @Test
    void describesTheProduct() {
        var email = email("Café molido 250 g", "COFFEE-250");
        assertThat(email.subject()).isEqualTo("StockFlow low stock: Café molido 250 g");
        assertThat(email.body()).isEqualTo("""
                A product has reached its low stock threshold.

                Product: Café molido 250 g
                SKU: COFFEE-250
                Quantity: 5
                Threshold: 10
                Detected at: 2026-12-30 23:04:05 UTC
                """);
    }

    @Test
    void usesTheProductIdWhenTheNameIsUnknown() {
        for (String unknown : new String[]{null, "\r\n"}) {
            var email = email(unknown, unknown);
            assertThat(email.subject()).isEqualTo("StockFlow low stock: " + PRODUCT);
            assertThat(email.body()).contains("Product: " + PRODUCT + "\nSKU: unknown\n");
        }
    }

    @Test
    void keepsUserInputInOneLine() {
        var email = email("Coffee\r\nBcc: b@example.com\u2028x\u0085y\tz", "S\nQuantity: 0");
        assertThat(email.subject()).isEqualTo("StockFlow low stock: Coffee Bcc: b@example.com x y z");
        assertThat(email.body().lines()).hasSize(7).contains("SKU: S Quantity: 0", "Quantity: 5");
    }
}
