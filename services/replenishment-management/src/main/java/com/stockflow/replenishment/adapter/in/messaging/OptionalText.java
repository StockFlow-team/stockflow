package com.stockflow.replenishment.adapter.in.messaging;

/** Product names and SKUs are only informative, so they never make an event invalid. */
final class OptionalText {
    static final int MAX_NAME_LENGTH = 150;
    static final int MAX_SKU_LENGTH = 64;

    private OptionalText() {}

    /** Returns null, which means unknown, for a value that is absent or cannot be stored. */
    static String known(String value, int maxLength) {
        return value == null || value.isBlank() || value.length() > maxLength || value.indexOf('\0') >= 0
                ? null : value;
    }
}
