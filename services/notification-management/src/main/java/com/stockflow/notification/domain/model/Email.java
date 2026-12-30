package com.stockflow.notification.domain.model;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** A plain text email. The ID is the messageId of the request, so a repeated email keeps its identity. */
public record Email(UUID id, String recipient, String subject, String body) {
    private static final DateTimeFormatter UTC_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    public static Email lowStock(LowStockNotification request, String recipient) {
        String name = singleLine(request.productName(), request.productId().toString());
        return new Email(request.messageId(), recipient, "StockFlow low stock: " + name, """
                A product has reached its low stock threshold.

                Product: %s
                SKU: %s
                Quantity: %d
                Threshold: %d
                Detected at: %s
                """.formatted(name, singleLine(request.productSku(), "unknown"), request.quantity(),
                request.threshold(), UTC_TIME.format(request.detectedAt())));
    }

    // Users choose these values. A line break could add a header to the email or a false line to its body.
    private static String singleLine(String value, String fallback) {
        if (value == null) return fallback;
        String line = value.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]+", " ").strip();
        return line.isEmpty() ? fallback : line;
    }
}
