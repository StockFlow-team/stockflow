package com.stockflow.expiration.domain.model;

import java.util.Locale;
import java.util.regex.Pattern;

public record BatchCode(String value) {
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    public BatchCode {
        if (value == null || !FORMAT.matcher(value.strip()).matches()) {
            throw new IllegalArgumentException("Invalid batch code");
        }
        value = value.strip().toUpperCase(Locale.ROOT);
    }
}
