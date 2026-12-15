package com.stockflow.identity.domain.model;

import java.util.Locale;

public record Email(String value) {
    public Email {
        value = value.strip().toLowerCase(Locale.ROOT);
        if (value.length() > 254 || value.isBlank()) {
            throw new IllegalArgumentException("Invalid email");
        }
    }
}
