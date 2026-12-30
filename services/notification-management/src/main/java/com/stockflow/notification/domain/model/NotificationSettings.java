package com.stockflow.notification.domain.model;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

/** Where a tenant receives its notifications. The recipient stays known while they are disabled. */
public record NotificationSettings(String recipientEmail, boolean enabled, Instant updatedAt) {
    /** The settings of a tenant that never saved any. */
    public static final NotificationSettings NONE = new NotificationSettings(null, false, null);

    private static final int MAX_EMAIL_LENGTH = 254;
    private static final String LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";

    // One ASCII address without a display name or quotes. Its characters cannot start another header or address.
    private static final Pattern EMAIL = Pattern.compile("(?=[^@]{1,64}@)"
            + "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]++(?:\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]++)*+"
            + "@(?:" + LABEL + "\\.)+" + LABEL);

    public NotificationSettings {
        if (recipientEmail != null && (recipientEmail.length() > MAX_EMAIL_LENGTH
                || !EMAIL.matcher(recipientEmail).matches())) {
            throw new IllegalArgumentException("The recipient must be one valid email address");
        }
        if (enabled && recipientEmail == null) {
            throw new IllegalArgumentException("Enabled notifications require a recipient");
        }
    }

    /** Whom to notify now, if anyone. */
    public Optional<String> activeRecipient() {
        return enabled ? Optional.of(recipientEmail) : Optional.empty();
    }
}
